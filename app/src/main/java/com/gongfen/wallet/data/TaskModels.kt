package com.gongfen.wallet.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import java.security.SecureRandom

object TaskStatus {
    const val OPEN = "OPEN"
    const val FULL = "FULL"
    const val COMPLETED = "COMPLETED"
    const val CANCELLED = "CANCELLED"
}

object ClaimStatus {
    const val CLAIMED = "CLAIMED"
    const val COMPLETED = "COMPLETED"
    const val SETTLED = "SETTLED"
}

@Serializable
@Entity(tableName = "tasks", indices = [Index("status"), Index("publisherId"), Index("createdAt")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val publisherId: String,
    val publisherName: String = "",
    val title: String,
    val durationMinutes: Int,
    /** 每人奖励，不是整单总额。 */
    val rewardMilli: Long,
    val requiredPeople: Int,
    val status: String = TaskStatus.OPEN,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "task_claims",
    primaryKeys = ["taskId", "userId"],
    indices = [Index("userId"), Index("settledAt"), Index("taskId")]
)
data class TaskClaimEntity(
    val taskId: String,
    val userId: String,
    val name: String = "",
    val claimedAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0,
    val settledAt: Long = 0,
    val settlementId: String = "",
    val settlementMilli: Long = 0,
    val settlementMinutes: Int = 0
) {
    val status: String
        get() = when {
            settledAt > 0 -> ClaimStatus.SETTLED
            completedAt > 0 -> ClaimStatus.COMPLETED
            else -> ClaimStatus.CLAIMED
        }
}

@Serializable
data class TaskPayload(
    val title: String,
    val durationMinutes: Int,
    val rewardMilli: Long,
    val publisherName: String = ""
)

@Serializable
data class TaskClaimWire(
    val userId: String,
    val claimedAt: Long = 0,
    val completedAt: Long = 0,
    val settledAt: Long = 0,
    val settlementId: String = "",
    val settlementMilli: Long = 0,
    val settlementMinutes: Int = 0
)

@Serializable
data class TaskWire(
    val taskId: String,
    val ciphertext: String,
    val requiredPeople: Int,
    val publisherId: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val claims: List<TaskClaimWire> = emptyList()
)

@Serializable
data class TaskBoardSnapshot(
    val tasks: List<TaskWire> = emptyList(),
    val serverAt: Long = 0
)

@Serializable
data class CreateTaskBody(
    val taskId: String,
    val ciphertext: String,
    val requiredPeople: Int
)

@Serializable
data class SettleTaskBody(
    val claimantId: String,
    val settlementId: String,
    val settlementMilli: Long = 0,
    val settlementMinutes: Int = 0
)

@Serializable
data class PointsBody(
    val name: String,
    val code: String,
    val invite: String
)

object TaskRules {
    const val MIN_DURATION = 1
    const val MAX_DURATION = 1440
    const val MAX_PEOPLE = 50

    fun totalBudget(rewardMilli: Long, people: Int): Long =
        (rewardMilli * people).coerceAtLeast(0)

    /** 默认按实际时长折算，金额不能超过每人奖励。 */
    fun defaultSettlement(rewardMilli: Long, taskMinutes: Int, actualMinutes: Int): Long {
        if (rewardMilli <= 0 || taskMinutes <= 0 || actualMinutes <= 0) return 0
        val raw = rewardMilli * actualMinutes.coerceAtMost(taskMinutes) / taskMinutes
        return raw.coerceIn(0, rewardMilli)
    }

    /**
     * 按“毫工分/分钟”计费时长的零和拆分：
     * - 时长权重份额  = 时长 ÷ 所有已完成且未结算的领取者时长之和
     * - 金额权重份额  = 结算金额 ÷ 所有已完成且未结算的领取者金额之和
     * 两者都严格零和，保证所有领取者都结算完后，发布者支出的总额 <= 他实际付出去的总额，
     * 不会出现“发布者额度只够一个人，却能按每人上限把每个人都结算一遍”的漏洞。
     * 返回 3 个元素：[时长份额, 金额份额, 是否最后一个待结算领取者]。
     */
    fun shareOf(
        actualMinutes: Int,
        amountMilli: Long,
        allMinutes: Int,
        allAmountsMilli: Long
    ): Triple<Int, Long, Boolean> {
        val minutesBase = allMinutes.coerceAtLeast(actualMinutes.coerceAtLeast(1))
        val amountBase = allAmountsMilli.coerceAtLeast(amountMilli.coerceAtLeast(0))
        val minutes = if (minutesBase <= 0) actualMinutes else {
            (actualMinutes.toLong() * actualMinutes / minutesBase).toInt().coerceAtLeast(1)
        }.coerceAtMost(actualMinutes)
        val amount = if (amountBase <= 0) amountMilli else {
            (amountMilli.toDouble() * amountMilli / amountBase).toLong().coerceIn(0L, amountMilli)
        }
        val last = allMinutes == actualMinutes && allAmountsMilli == amountMilli
        return Triple(minutes, amount, last)
    }

    /**
     * 发布者可用额度（余额 + 信用）能否覆盖一次结算。
     * - [alreadyReservedMilli]：该任务其它“已完成未结算”领取者按当前金额的上限总额
     * - [alreadySpentMilli]：该任务其它已结算领取者实际花掉的钱
     * - [lastClaimant]：本次是不是最后一个待结算的人
     *
     * 不是最后一个：按份额校验；是最后一个：必须能把剩余预算结清。
     */
    fun settleShortfall(
        balance: Long,
        creditLimit: Long,
        alreadySpentMilli: Long,
        alreadyReservedMilli: Long,
        minutesShare: Int,
        amountShare: Long,
        lastClaimant: Boolean
    ): Long {
        val available = balance + creditLimit - alreadySpentMilli
        return if (lastClaimant) {
            (alreadyReservedMilli - available).coerceAtLeast(0)
        } else {
            (amountShare - available).coerceAtLeast(0)
        }
    }

    fun validDuration(minutes: Int): Boolean = minutes in MIN_DURATION..MAX_DURATION
    fun validPeople(people: Int): Boolean = people in 1..MAX_PEOPLE
}

object PointsRules {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val codeRegex = Regex("^[A-Z0-9]{4,8}$")

    fun normalizeCode(raw: String): String =
        raw.trim().uppercase().filter { it.isLetterOrDigit() }

    fun validCode(code: String): Boolean = codeRegex.matches(normalizeCode(code))

    fun normalizeName(raw: String): String = raw.trim()

    fun validName(name: String): Boolean = normalizeName(name).length in 2..20

    /** 加入码统一 8 位：随机码、校验码、界面提示三处共用这一个常量。 */
    const val CODE_LENGTH = 8

    fun randomCode(length: Int = CODE_LENGTH): String {
        val random = SecureRandom()
        return buildString { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }
    }
}
