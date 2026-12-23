package com.gongfen.wallet.data

import android.content.Context
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.crypto.KeystoreBox
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.UUID

class TeamPrefs(context: Context, teamId: String = "") {    private val prefs = context.applicationContext.getSharedPreferences(
        if (teamId.isBlank()) "gongfen_team" else "gongfen_team_$teamId",
        Context.MODE_PRIVATE
    )

    var pointsName: String
        get() = normalizePointsName(
            prefs.getString("points_name", prefs.getString("currency_name", Defaults.CURRENCY))
                .orEmpty().ifBlank { Defaults.CURRENCY }
        )
        set(value) = prefs.edit().putString("points_name", normalizePointsName(value.ifBlank { Defaults.CURRENCY })).apply()

    var pointsCode: String
        get() = prefs.getString("points_code", "").orEmpty()
        set(value) = prefs.edit().putString("points_code", PointsRules.normalizeCode(value)).apply()

    var currencyName: String
        get() = pointsName
        set(value) { pointsName = value }

    var resetAt: Long
        get() = prefs.getLong("reset_at", 0L)
        set(value) = prefs.edit().putLong("reset_at", value).apply()

    var teamName: String
        get() = prefs.getString("team_name", Defaults.TEAM_NAME).orEmpty().ifBlank { Defaults.TEAM_NAME }
        set(value) = prefs.edit().putString("team_name", value.ifBlank { Defaults.TEAM_NAME }).apply()

    var soundEnabled: Boolean
        get() = prefs.getBoolean("sound_enabled", true)
        set(value) = prefs.edit().putBoolean("sound_enabled", value).apply()

    var soundVolume: Float
        get() = prefs.getFloat("sound_volume", 0.8f)
        set(value) = prefs.edit().putFloat("sound_volume", value.coerceIn(0f, 1f)).apply()

    var vibrationEnabled: Boolean
        get() = prefs.getBoolean("vibration_enabled", true)
        set(value) = prefs.edit().putBoolean("vibration_enabled", value).apply()

    var pendingInviteJson: String
        get() = prefs.getString("pending_invite_json", "").orEmpty()
        set(value) = prefs.edit().putString("pending_invite_json", value).apply()

    var pendingJoinAnnounce: Boolean
        get() = prefs.getBoolean("pending_join_announce", false)
        set(value) = prefs.edit().putBoolean("pending_join_announce", value).apply()

    var coverImage: String
        get() = prefs.getString("cover_image", "").orEmpty()
        set(value) = prefs.edit().putString("cover_image", value).apply()

    // ---------- 每个字段的"最后写入时间"，用来解决本地/云端互相覆盖 ----------

    /** 字段最后一次被写入的时刻；0 表示没记过（老版本装的）。 */
    fun stampOf(field: String): Long = prefs.getLong("stamp_$field", 0L)

    fun putStamped(field: String, value: String, stamp: Long) {
        prefs.edit()
            .putString(field, value)
            .putLong("stamp_$field", stamp)
            .apply()
    }

    var teamNameStamp: Long
        get() = stampOf("team_name")
        set(value) = prefs.edit().putLong("stamp_team_name", value).apply()

    var pointsNameStamp: Long
        get() = stampOf("points_name")
        set(value) = prefs.edit().putLong("stamp_points_name", value).apply()

    var coverStamp: Long
        get() = stampOf("cover_image")
        set(value) = prefs.edit().putLong("stamp_cover_image", value).apply()

    /**
     * 云端目录"已知最新"的版本号。
     * applyCatalog 只在这个值变大的时候才允许覆盖本地，否则就是拿旧数据倒灌。
     */
    var cloudVersion: Long
        get() = prefs.getLong("cloud_catalog_version", 0L)
        set(value) = prefs.edit().putLong("cloud_catalog_version", value).apply()

    fun clearBalances() {
        resetAt = System.currentTimeMillis()
    }

    private fun normalizePointsName(value: String): String =
        if (value == "公分") "工分" else value
}

class AppPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gongfen_app", Context.MODE_PRIVATE)
    var darkMode: Boolean
        get() = prefs.getBoolean("dark_mode", false)
        set(value) = prefs.edit().putBoolean("dark_mode", value).apply()
}

class IdentityStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gongfen_identity", Context.MODE_PRIVATE)

    fun load(): IdentityData? = runCatching {
        prefs.getString("blob", null)?.let { KeystoreBox.decrypt(it) }
            ?.let { JsonCodec.json.decodeFromString<IdentityData>(it) }
            ?.normalized()
    }.getOrNull()

    fun save(identity: IdentityData) {
        val normalized = identity.normalized()
        val active = normalized.toMembership()
        val list = normalized.memberships.map { if (it.teamId == active.teamId) active else it }
        val stored = normalized.copy(activeTeamId = active.teamId, memberships = list)
        prefs.edit().putString("blob", KeystoreBox.encrypt(JsonCodec.json.encodeToString(stored))).apply()
    }

    fun switchTo(teamId: String): IdentityData? {
        val current = load() ?: return null
        val target = current.memberships.firstOrNull { it.teamId == teamId } ?: return null
        val switched = current.withMembership(target)
        save(switched)
        return load()
    }

    fun addMembership(invite: InvitePayload): IdentityData? {
        val current = load() ?: return null
        current.memberships.firstOrNull { it.teamId == invite.teamId }?.let {
            save(current.withMembership(it))
            return load()
        }
        val membership = CommunityMembership(
            teamId = invite.teamId,
            teamName = invite.teamName,
            role = "WORKER",
            teamKey = invite.teamKey,
            adminId = invite.adminId,
            adminEncPub = invite.adminEncPub,
            adminSigPub = invite.adminSigPub,
            pointsName = invite.pointsName.ifBlank { Defaults.CURRENCY },
            pointsCode = invite.pointsCode,
            joinedAt = System.currentTimeMillis()
        )
        val next = current.copy(memberships = current.memberships + membership).withMembership(membership)
        save(next)
        return load()
    }

    fun updateMembership(identity: IdentityData) {
        save(identity)
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    fun createAdmin(
        name: String,
        teamName: String,
        relayUrl: String,
        joinYear: Int,
        joinMonth: Int,
        pointsName: String = Defaults.CURRENCY,
        pointsCode: String = PointsRules.randomCode()
    ): IdentityData {
        val enc = CryptoBox.newKeyPair()
        val sig = CryptoBox.newKeyPair()
        val userId = "GF-" + CryptoBox.sha256(CryptoBox.unb64(CryptoBox.encodePublic(enc.public)))
            .take(8).joinToString("") { "%02x".format(it) }
        return IdentityData(
            userId = userId,
            teamId = UUID.randomUUID().toString().replace("-", "").take(16),
            role = "ADMIN",
            name = name.ifBlank { "管理员" },
            teamName = teamName.ifBlank { Defaults.TEAM_NAME },
            encPriv = CryptoBox.encodePrivate(enc.private),
            encPub = CryptoBox.encodePublic(enc.public),
            sigPriv = CryptoBox.encodePrivate(sig.private),
            sigPub = CryptoBox.encodePublic(sig.public),
            mailboxToken = CryptoBox.b64(CryptoBox.randomBytes(32)),
            teamKey = CryptoBox.b64(CryptoBox.randomBytes(32)),
            adminId = userId,
            adminEncPub = CryptoBox.encodePublic(enc.public),
            adminSigPub = CryptoBox.encodePublic(sig.public),
            recoveryCode = CryptoBox.newRecoveryCode(),
            relayUrl = relayUrl,
            joinYear = joinYear,
            joinMonth = joinMonth,
            pointsName = pointsName,
            pointsCode = PointsRules.normalizeCode(pointsCode)
        ).let { base ->
            base.copy(activeTeamId = base.teamId, memberships = listOf(base.toMembership()))
        }
    }

    fun createEmployee(
        name: String,
        invite: InvitePayload,
        relayUrl: String,
        joinYear: Int,
        joinMonth: Int
    ): IdentityData {
        val enc = CryptoBox.newKeyPair()
        val sig = CryptoBox.newKeyPair()
        val userId = "GF-" + CryptoBox.sha256(CryptoBox.unb64(CryptoBox.encodePublic(enc.public)))
            .take(8).joinToString("") { "%02x".format(it) }
        return IdentityData(
            userId = userId,
            teamId = invite.teamId,
            role = "WORKER",
            name = name.ifBlank { "员工" },
            teamName = invite.teamName,
            encPriv = CryptoBox.encodePrivate(enc.private),
            encPub = CryptoBox.encodePublic(enc.public),
            sigPriv = CryptoBox.encodePrivate(sig.private),
            sigPub = CryptoBox.encodePublic(sig.public),
            mailboxToken = CryptoBox.b64(CryptoBox.randomBytes(32)),
            teamKey = invite.teamKey,
            adminId = invite.adminId,
            adminEncPub = invite.adminEncPub,
            adminSigPub = invite.adminSigPub,
            recoveryCode = CryptoBox.newRecoveryCode(),
            relayUrl = relayUrl.ifBlank { invite.relayUrl },
            joinYear = joinYear,
            joinMonth = joinMonth,
            pointsName = invite.pointsName.ifBlank { Defaults.CURRENCY },
            pointsCode = invite.pointsCode
        ).let { base ->
            base.copy(activeTeamId = base.teamId, memberships = listOf(base.toMembership()))
        }
    }
}

/**
 * 云端备份的内容 = **只看用户自己**的那部分数据。
 *
 * 社区配置（社区名、积分名、加入码、背景图）不在这里：
 * 它们属于团队，由加密目录 /v1/team/{id}/catalog + Registry 里的 points 记录承载，
 * 所有成员共享一份，不该按用户各存一遍。
 * 恢复时先从这里拿回身份和账本，再单独 downloadCatalog 拿回社区设置。
 */
@Serializable
data class BackupBundle(
    val identity: IdentityData,
    val jobs: List<JobSnapshot> = emptyList(),
    val members: List<TeamMemberEntity> = emptyList(),
    val ledgerOps: List<LedgerOpEntity> = emptyList(),
    val sessions: List<WorkSessionEntity> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val taskClaims: List<TaskClaimEntity> = emptyList(),
    val pendingMail: List<OutboxEntity> = emptyList(),
    val resetAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis()
)
