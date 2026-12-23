@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.gongfen.wallet.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import java.util.Calendar
import java.util.UUID

// ---------------- Room ----------------

@Serializable
@Entity(tableName = "jobs")
data class JobEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val emoji: String = "🧰",
    /** 每 rateMinutes 分钟给 rateMilli 工分。 */
    val rateMilli: Long,
    val rateMinutes: Int = 60,
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
    val version: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "sessions", indices = [Index("endedAt")])
data class WorkSessionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val jobId: String,
    val jobName: String,
    val emoji: String,
    @JsonNames("rateMilliPerHour")
    val rateMilli: Long = 0,
    val rateMinutes: Int = 60,
    val payerIdsJson: String = "[]",
    val startedAt: Long,
    val endedAt: Long = 0,
    val activeMs: Long = 0,
    val pointsMilli: Long = 0,
    val status: String = "EARNED"
)

@Serializable
@Entity(tableName = "members", indices = [Index(value = ["userId"], unique = true)])
data class TeamMemberEntity(
    @PrimaryKey val userId: String,
    val name: String,
    val bio: String = "",
    val color: String = "#07C160",
    val encPub: String = "",
    val sigPub: String = "",
    val isAdmin: Boolean = false,
    val joinYear: Int = 0,
    val joinMonth: Int = 0,
    val founder: Boolean = false,
    val joinedAt: Long = System.currentTimeMillis(),
    val lastSeen: Long = System.currentTimeMillis()
)

@Serializable
data class LedgerParticipant(
    val userId: String,
    val name: String,
    /** 正数=欠账（信用占用），负数=盈余（越负越富）。所有 delta 之和必须为 0。 */
    val deltaMilli: Long
)

@Serializable
@Entity(tableName = "ledger_ops", indices = [Index("occurredAt"), Index("sessionId")])
data class LedgerOpEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val kind: String,
    val title: String,
    val note: String = "",
    val totalMilli: Long = 0,
    val participantsJson: String = "[]",
    val jobName: String = "",
    val sessionId: String = "",
    val occurredAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val status: String = "LOCAL",
    val envelopeId: String = ""
) {
    fun participants(): List<LedgerParticipant> = JsonCodec.decodeParticipants(participantsJson)
}

@Serializable
@Entity(tableName = "outbox", indices = [Index("createdAt")])
data class OutboxEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val toUserId: String,
    val kind: String,
    val envelopeJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val status: String = "PENDING"
)

@Entity(tableName = "inbox")
data class InboxEntity(
    @PrimaryKey val envelopeId: String,
    val receivedAt: Long = System.currentTimeMillis(),
    val kind: String = ""
)

// ---------------- 会员等级 / 信用 ----------------

enum class MemberTier(val label: String) {
    NEW("刚来"),
    VIP("VIP"),
    FOUNDER("开荒元老")
}

object Membership {
    const val VIP_MILLI = 2_000_000L
    const val FOUNDER_MILLI = 10_000_000L

    fun tier(member: TeamMemberEntity, now: Long = System.currentTimeMillis()): MemberTier {
        if (member.founder) return MemberTier.FOUNDER
        if (member.joinYear <= 0) return MemberTier.NEW
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val nowYear = calendar.get(Calendar.YEAR)
        val nowMonth = calendar.get(Calendar.MONTH) + 1
        val joinMonth = if (member.joinMonth in 1..12) member.joinMonth else 1
        val months = (nowYear - member.joinYear) * 12 + (nowMonth - joinMonth)
        return if (months >= 12) MemberTier.VIP else MemberTier.NEW
    }

    fun creditLimitMilli(tier: MemberTier): Long = when (tier) {
        MemberTier.FOUNDER -> FOUNDER_MILLI
        MemberTier.VIP -> VIP_MILLI
        MemberTier.NEW -> 0L
    }

    fun creditLimitMilli(member: TeamMemberEntity): Long = creditLimitMilli(tier(member))

    fun joinText(member: TeamMemberEntity): String {
        if (member.joinYear <= 0) return "未填加入时间"
        return if (member.joinMonth in 1..12) "${member.joinYear}年${member.joinMonth}月" else "${member.joinYear}年"
    }

    fun tenureText(member: TeamMemberEntity, now: Long = System.currentTimeMillis()): String {
        if (member.joinYear <= 0) return "新人"
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val months = (calendar.get(Calendar.YEAR) - member.joinYear) * 12 +
            (calendar.get(Calendar.MONTH) + 1 - (if (member.joinMonth in 1..12) member.joinMonth else 1))
        if (months < 1) return "本月加入"
        val years = months / 12
        val rest = months % 12
        return buildString {
            if (years > 0) append("${years}年")
            if (rest > 0) append("${rest}个月")
        } + "会员"
    }
}

// ---------------- 零和账本 ----------------

object LedgerMath {
    fun balances(ops: List<LedgerOpEntity>): Map<String, Long> {
        val result = linkedMapOf<String, Long>()
        for (op in ops) {
            for (p in op.participants()) {
                result[p.userId] = (result[p.userId] ?: 0L) + p.deltaMilli
            }
        }
        return result
    }

    fun balanceFor(ops: List<LedgerOpEntity>, userId: String): Long =
        ops.sumOf { op -> op.participants().filter { it.userId == userId }.sumOf { it.deltaMilli } }

    fun valid(op: LedgerOpEntity): Boolean {
        val parts = op.participants()
        return parts.isNotEmpty() && parts.sumOf { it.deltaMilli } == 0L
    }

    /** 把总额精确拆成 n 份，余数给前几份，保证拆分后总和完全相等。 */
    fun split(totalMilli: Long, n: Int): List<Long> {
        if (n <= 0) return emptyList()
        val base = totalMilli / n
        val remainder = totalMilli % n
        return List(n) { index -> base + if (index < remainder) 1 else 0 }
    }

    /** 正常余额：正数=盈余，负数=欠账；透支下限是 -creditLimit。 */
    fun shortfall(balance: Long, delta: Long, creditLimit: Long): Long {
        val after = balance + delta
        val floor = -creditLimit
        return (floor - after).coerceAtLeast(0)
    }
}

object JsonCodec {
    val json = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encodeParticipants(parts: List<LedgerParticipant>): String =
        json.encodeToString(kotlinx.serialization.builtins.ListSerializer(LedgerParticipant.serializer()), parts)

    fun decodeParticipants(raw: String): List<LedgerParticipant> = runCatching {
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(LedgerParticipant.serializer()), raw)
    }.getOrDefault(emptyList())
}

object Amounts {
    const val MILLI_PER_POINT = 1000L

    fun format(milli: Long): String {
        val sign = if (milli < 0) "-" else ""
        val abs = kotlin.math.abs(milli)
        val roundedCents = (abs + 5) / 10
        val whole = roundedCents / 100
        val cents = roundedCents % 100
        return "$sign$whole.${cents.toString().padStart(2, '0')}"
    }

    fun points(milli: Long): String = format(milli)
}

object Defaults {
    const val TEAM_NAME = "山居工会"
    const val CURRENCY = "工分"
    const val RELAY = com.gongfen.wallet.BuildConfig.RELAY_URL
    // name, emoji, 每 rateMinutes 分钟给 rateMilli
    val jobs = listOf(
        JobSeed("洗碗", "🍽️", 240_000L, 480),
        JobSeed("开挖机", "🚜", 1_600_000L, 480),
        JobSeed("做饭", "🍳", 160_000L, 480),
        JobSeed("种菜", "🌱", 120_000L, 480)
    )
}

data class JobSeed(val name: String, val emoji: String, val rateMilli: Long, val rateMinutes: Int)

// ---------------- 网络 / 加密 ----------------

@Serializable
data class CommunityMembership(
    val teamId: String,
    val teamName: String,
    val role: String,
    val teamKey: String,
    val adminId: String,
    val adminEncPub: String,
    val adminSigPub: String,
    val joinYear: Int = 0,
    val joinMonth: Int = 0,
    val founder: Boolean = false,
    val pointsName: String = Defaults.CURRENCY,
    val pointsCode: String = "",
    val catalogVersion: Long = 1,
    val joinedAt: Long = System.currentTimeMillis()
) {
    val isAdmin: Boolean get() = role == "ADMIN"
}

@Serializable
data class IdentityData(
    val userId: String,
    val teamId: String,
    val role: String,
    val name: String,
    val teamName: String,
    val encPriv: String,
    val encPub: String,
    val sigPriv: String,
    val sigPub: String,
    val mailboxToken: String,
    val teamKey: String,
    val adminId: String,
    val adminEncPub: String,
    val adminSigPub: String,
    val recoveryCode: String,
    val relayUrl: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val catalogVersion: Long = 1,
    val joinYear: Int = 0,
    val joinMonth: Int = 0,
    val founder: Boolean = false,
    val bio: String = "",
    val pointsName: String = "",
    val pointsCode: String = "",
    val activeTeamId: String = "",
    val memberships: List<CommunityMembership> = emptyList()
) {
    val isAdmin: Boolean get() = role == "ADMIN"

    fun toMembership(): CommunityMembership = CommunityMembership(
        teamId = teamId,
        teamName = teamName,
        role = role,
        teamKey = teamKey,
        adminId = adminId,
        adminEncPub = adminEncPub,
        adminSigPub = adminSigPub,
        joinYear = joinYear,
        joinMonth = joinMonth,
        founder = founder,
        pointsName = pointsName,
        pointsCode = pointsCode,
        catalogVersion = catalogVersion,
        joinedAt = createdAt
    )

    fun withMembership(m: CommunityMembership): IdentityData = copy(
        teamId = m.teamId,
        teamName = m.teamName,
        role = m.role,
        teamKey = m.teamKey,
        adminId = m.adminId,
        adminEncPub = m.adminEncPub,
        adminSigPub = m.adminSigPub,
        joinYear = m.joinYear,
        joinMonth = m.joinMonth,
        founder = m.founder,
        pointsName = m.pointsName,
        pointsCode = m.pointsCode,
        catalogVersion = m.catalogVersion,
        activeTeamId = m.teamId
    )

    fun normalized(): IdentityData {
        val list = if (memberships.isEmpty()) listOf(toMembership()) else memberships
        val active = activeTeamId.ifBlank { teamId }
        val target = list.firstOrNull { it.teamId == active } ?: list.first()
        return withMembership(target).copy(
            activeTeamId = target.teamId,
            memberships = list.map { if (it.teamId == target.teamId) target else it }
        )
    }
}

@Serializable
data class ProfileRecord(
    val userId: String,
    val name: String,
    val teamId: String,
    val teamName: String,
    val role: String,
    val encPub: String,
    val sigPub: String,
    val issuedAt: Long,
    val joinYear: Int = 0,
    val joinMonth: Int = 0,
    val bio: String = "",
    val sig: String = ""
)

@Serializable
data class MemberSnapshot(
    val userId: String,
    val name: String,
    val bio: String = "",
    val encPub: String,
    val sigPub: String,
    val isAdmin: Boolean,
    val joinYear: Int,
    val joinMonth: Int,
    val founder: Boolean
)

@Serializable
data class CatalogPayload(
    val version: Long,
    val currencyName: String = Defaults.CURRENCY,
    val jobs: List<JobSnapshot> = emptyList(),
    val members: List<MemberSnapshot> = emptyList(),
    val removedMemberIds: Set<String> = emptySet(),
    val resetAt: Long = 0,
    val pointsName: String = "",
    val pointsCode: String = "",
    val teamName: String = "",
    val coverImage: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class JobSnapshot(
    val id: String,
    val name: String,
    val emoji: String,
    @JsonNames("rateMilliPerHour")
    val rateMilli: Long = 0,
    val rateMinutes: Int = 60,
    val enabled: Boolean = true,
    val sortOrder: Int = 0
)

@Serializable
data class InvitePayload(
    val teamId: String,
    val teamName: String,
    val adminId: String,
    val adminName: String,
    val adminEncPub: String,
    val adminSigPub: String,
    val teamKey: String,
    val catalogJson: String,
    val relayUrl: String,
    val issuedAt: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val pointsName: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val pointsCode: String = "",
    val sig: String = ""
) {
    fun unsignedJson(): String = JsonCodec.json.encodeToString(InvitePayload.serializer(), copy(sig = ""))
}

@Serializable
data class EnvelopeHeader(
    val v: Int = 1,
    val id: String,
    val teamId: String,
    val from: String,
    val to: String,
    val kind: String,
    val ephPub: String,
    val senderSigPub: String,
    val iv: String,
    val ts: Long,
    val sig: String = ""
)

@Serializable
data class Envelope(
    val header: EnvelopeHeader,
    val ciphertext: String
)

@Serializable
data class EnvelopePayload(
    val note: String = "",
    val originalId: String = "",
    val opJson: String = "",
    val snapshotJson: String = "",
    val jobJson: String = "",
    val deletedJobId: String = "",
    val resetAt: Long = 0,
    val joinYear: Int = 0,
    val joinMonth: Int = 0,
    val founder: Boolean = false,
    val profile: ProfileRecord? = null,
    val issuedAt: Long = System.currentTimeMillis()
)

@Serializable
data class RelayMail(val messageId: String, val envelope: Envelope)

@Serializable
data class MailList(val messages: List<RelayMail> = emptyList())

@Serializable
data class MailPost(val to: String, val envelope: Envelope)

@Serializable
data class AckBody(val ids: List<String>, val rejected: List<String> = emptyList())

@Serializable
data class InviteBody(val invite: String)

@Serializable
data class BlobBody(val blob: String)

@Serializable
data class StringResult(val ok: Boolean = true, val error: String = "")

@Serializable
data class RegisterBody(
    val userId: String,
    val teamId: String,
    val name: String,
    val role: String,
    val encPub: String,
    val sigPub: String,
    val token: String,
    val recoveryHash: String,
    val profile: String = ""
)

@Serializable
data class BackupBody(val blob: String)

@Serializable
data class JoinBody(val invite: String)

@Serializable
data class TeamCatalogBody(val ciphertext: String, val version: Long)

object InviteLinks {
    const val PREFIX = "gongfen://join?code="
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun codeOf(text: String): String? {
        val raw = text.trim()
        val value = if (raw.startsWith(PREFIX)) raw.removePrefix(PREFIX) else raw
        return PointsRules.normalizeCode(value).takeIf { PointsRules.validCode(it) }
    }

    fun qr(code: String): String = PREFIX + code.uppercase()
}

object PayLinks {
    const val PREFIX = "gongfen://pay?u="
    fun qr(userId: String): String = PREFIX + userId
    fun userIdOf(text: String): String? {
        val raw = text.trim()
        if (!raw.startsWith(PREFIX)) return null
        return raw.removePrefix(PREFIX).trim().takeIf { it.startsWith("GF-") && it.length <= 40 }
    }
}
