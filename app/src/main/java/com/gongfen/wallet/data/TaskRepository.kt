package com.gongfen.wallet.data

import androidx.room.withTransaction
import com.gongfen.wallet.crypto.CryptoBox
import kotlinx.serialization.encodeToString
import java.util.UUID

class TaskRepository(private val repo: WalletRepository) {
    private val db = repo.db

    val tasks = db.taskDao().observe()
    val claims = db.taskClaimDao().observe()

    fun claimsFor(userId: String) = db.taskClaimDao().observeForUser(userId)

    suspend fun refresh(identity: IdentityData): Result<Int> = runCatching {
        val snapshot = repo.relay.fetchTasks(identity).getOrThrow()
        val memberNames = db.memberDao().all().associate { it.userId to it.name }
        val oldClaims = db.taskClaimDao().all().associateBy { it.taskId to it.userId }
        val newTasks = mutableListOf<TaskEntity>()
        val newClaims = mutableListOf<TaskClaimEntity>()
        for (wire in snapshot.tasks) {
            val aad = "task:${identity.teamId}:${wire.taskId}"
            val plain = CryptoBox.symmetricOpen(identity.teamKey, wire.ciphertext, aad) ?: continue
            val payload = runCatching { JsonCodec.json.decodeFromString<TaskPayload>(plain) }.getOrNull() ?: continue
            newTasks += TaskEntity(
                id = wire.taskId,
                publisherId = wire.publisherId,
                publisherName = payload.publisherName.ifBlank { memberNames[wire.publisherId].orEmpty() },
                title = payload.title,
                durationMinutes = payload.durationMinutes,
                rewardMilli = payload.rewardMilli,
                requiredPeople = wire.requiredPeople,
                status = wire.status,
                createdAt = wire.createdAt,
                updatedAt = wire.updatedAt
            )
            for (c in wire.claims) {
                val old = oldClaims[wire.taskId to c.userId]
                newClaims += TaskClaimEntity(
                    taskId = wire.taskId,
                    userId = c.userId,
                    name = memberNames[c.userId] ?: old?.name.orEmpty(),
                    claimedAt = c.claimedAt,
                    completedAt = c.completedAt,
                    settledAt = c.settledAt,
                    settlementId = c.settlementId,
                    settlementMilli = c.settlementMilli,
                    settlementMinutes = c.settlementMinutes
                )
            }
        }
        db.withTransaction {
            db.taskDao().clear()
            db.taskClaimDao().clear()
            db.taskDao().upsertAll(newTasks)
            db.taskClaimDao().upsertAll(newClaims)
        }
        newTasks.size
    }

    suspend fun publish(
        identity: IdentityData,
        title: String,
        durationMinutes: Int,
        rewardMilli: Long,
        requiredPeople: Int
    ): Result<Unit> {
        if (identity.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包，不能发布任务"))
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return Result.failure(IllegalArgumentException("任务名称不能为空"))
        if (!TaskRules.validDuration(durationMinutes)) return Result.failure(IllegalArgumentException("任务时长要在 1~1440 分钟"))
        if (rewardMilli <= 0) return Result.failure(IllegalArgumentException("奖励必须大于 0"))
        if (!TaskRules.validPeople(requiredPeople)) return Result.failure(IllegalArgumentException("需要人数要在 1~50"))
        val total = TaskRules.totalBudget(rewardMilli, requiredPeople)
        val available = repo.availableCredit(identity.userId)
        if (available < total) {
            return Result.failure(CreditException(total - available, identity.name))
        }
        val taskId = UUID.randomUUID().toString()
        val payload = TaskPayload(cleanTitle, durationMinutes, rewardMilli, identity.name)
        val ciphertext = CryptoBox.symmetricSeal(
            identity.teamKey,
            JsonCodec.json.encodeToString(payload),
            "task:${identity.teamId}:$taskId"
        )
        return runCatching {
            repo.relay.createTask(identity, taskId, ciphertext, requiredPeople).getOrThrow()
            refresh(identity).getOrThrow()
        }
    }

    suspend fun claim(identity: IdentityData, taskId: String): Result<Unit> {
        if (identity.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包，不能领取任务"))
        val task = db.taskDao().byId(taskId) ?: return Result.failure(IllegalArgumentException("任务不存在"))
        if (task.publisherId == identity.userId) return Result.failure(IllegalArgumentException("不能领取自己发布的任务"))
        if (task.status != TaskStatus.OPEN) return Result.failure(IllegalArgumentException("这个任务已经不收人了"))
        return runCatching {
            repo.relay.claimTask(identity, taskId).getOrThrow()
            refresh(identity).getOrThrow()
        }
    }

    suspend fun complete(identity: IdentityData, taskId: String): Result<Unit> = runCatching {
        repo.relay.completeTask(identity, taskId).getOrThrow()
        refresh(identity).getOrThrow()
    }

    suspend fun settle(
        identity: IdentityData,
        taskId: String,
        claimantId: String,
        actualMinutes: Int,
        amountMilli: Long
    ): Result<Unit> {
        val task = db.taskDao().byId(taskId)
            ?: return Result.failure(IllegalArgumentException("任务不存在"))
        val claim = db.taskClaimDao().byId(taskId, claimantId)
            ?: return Result.failure(IllegalArgumentException("领取记录不存在"))
        if (claim.settledAt > 0) {
            return Result.failure(IllegalArgumentException("这一单已经结算过了"))
        }
        val siblings = db.taskClaimDao().forTask(taskId)
        val op = repo.createTaskSettlement(identity, task, claim, actualMinutes, amountMilli, siblings)
            .getOrElse { return Result.failure(it) }
        val settlementId = op.id
        return runCatching {
            repo.relay.settleTask(identity, taskId, claimantId, settlementId, amountMilli, actualMinutes).getOrThrow()
            val settled = claim.copy(
                settledAt = System.currentTimeMillis(),
                settlementId = settlementId,
                settlementMilli = amountMilli,
                settlementMinutes = actualMinutes
            )
            db.taskClaimDao().upsertAll(listOf(settled))
            refresh(identity).getOrThrow()
        }.onFailure {
            // 中转失败就别把本地这笔流水留着：它是 SEALED 的，留着就是一笔谁都收不回的钱。
            runCatching { db.ledgerOpDao().deleteById(settlementId) }
        }.map { }
    }

    suspend fun openTasks(): List<TaskEntity> =
        db.taskDao().all().filter { it.status == TaskStatus.OPEN }

    suspend fun task(id: String): TaskEntity? = db.taskDao().byId(id)
    suspend fun claim(taskId: String, userId: String): TaskClaimEntity? = db.taskClaimDao().byId(taskId, userId)
}
