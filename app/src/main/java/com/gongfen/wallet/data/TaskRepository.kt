package com.gongfen.wallet.data

import androidx.room.withTransaction
import com.gongfen.wallet.crypto.CryptoBox
import kotlinx.serialization.encodeToString
import java.util.UUID

@kotlinx.serialization.Serializable
internal data class SettlementIntent(
    val team: String, val claim: TaskClaimEntity, val minutes: Int, val op: LedgerOpEntity
)

internal suspend fun finishSettlement(
    submit: suspend () -> Unit,
    refresh: suspend () -> Unit
): Result<Unit> {
    try {
        submit()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return Result.failure(IllegalStateException("结算待对账，已预留额度，将自动重试：" + e.message, e))
    }
    // 远端确认和本地事务均已完成。目录拉取失败交给下一轮同步。
    try {
        refresh()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        // No compensation after commit.
    }
    return Result.success(Unit)
}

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
            // A partial or undecodable snapshot is not evidence of deletion.
            val local = db.taskDao().all().associateBy { it.id }
            val accepted = newTasks.filter { (local[it.id]?.updatedAt ?: Long.MIN_VALUE) <= it.updatedAt }
            val ids = accepted.mapTo(mutableSetOf()) { it.id }
            val prior = db.taskClaimDao().all().associateBy { it.taskId to it.userId }
            val present = newClaims.mapTo(mutableSetOf()) { it.taskId to it.userId }
            for ((key, claim) in prior) {
                if (claim.taskId in ids && key !in present) {
                    db.taskClaimDao().removeUnfinished(claim.taskId, claim.userId, claim.claimedAt)
                }
            }
            db.taskDao().upsertAll(accepted)
            db.taskClaimDao().upsertAll(newClaims.filter { claim ->
                val before = prior[claim.taskId to claim.userId]
                claim.taskId in ids && !(before != null &&
                    ((before.settledAt > 0 && claim.settledAt == 0L) ||
                     (before.completedAt > 0 && claim.completedAt == 0L)))
            })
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
            refresh(identity)
            Unit
        }
    }

    suspend fun claim(identity: IdentityData, taskId: String): Result<Unit> {
        if (identity.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包，不能领取任务"))
        val task = db.taskDao().byId(taskId) ?: return Result.failure(IllegalArgumentException("任务不存在"))
        if (task.publisherId == identity.userId) return Result.failure(IllegalArgumentException("不能领取自己发布的任务"))
        if (db.taskClaimDao().byId(taskId, identity.userId) != null) return Result.success(Unit)
        if (task.status != TaskStatus.OPEN) return Result.failure(IllegalArgumentException("这个任务已经不收人了"))
        return runCatching {
            repo.relay.claimTask(identity, taskId).getOrThrow()
            refresh(identity)
            Unit
        }
    }

    suspend fun release(identity: IdentityData, claim: TaskClaimEntity): Result<Unit> = runCatching {
        require(identity.userId == claim.userId && claim.completedAt == 0L && claim.settledAt == 0L)
        repo.relay.releaseTask(identity, claim.taskId, claim.claimedAt).getOrThrow()
        db.taskClaimDao().removeUnfinished(claim.taskId, claim.userId, claim.claimedAt)
        refresh(identity)
        Unit
    }

    suspend fun complete(identity: IdentityData, taskId: String): Result<Unit> = runCatching {
        repo.relay.completeTask(identity, taskId).getOrThrow()
        refresh(identity)
        Unit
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
        val op = repo.createTaskSettlement(identity, task, claim, actualMinutes, amountMilli)
            .getOrElse { return Result.failure(it) }
        return finishSettlement(
            submit = { submit(identity, op.id).getOrThrow() },
            refresh = { refresh(identity).getOrThrow() }
        )
    }

    suspend fun resumeSettlements(identity: IdentityData) {
        for (row in db.outboxDao().intents()) {
            val intent = JsonCodec.json.decodeFromString<SettlementIntent>(row.envelopeJson)
            if (intent.team == identity.teamId && intent.op.createdBy == identity.userId) submit(identity, row.id)
        }
    }

    private suspend fun submit(identity: IdentityData, id: String): Result<Unit> = runCatching {
        val row = db.outboxDao().intents().find { it.id == id }
        if (row == null) {
            check(db.ledgerOpDao().byId(id) != null)
            return@runCatching
        }
        val intent = JsonCodec.json.decodeFromString<SettlementIntent>(row.envelopeJson)
        val claim = intent.claim
        val op = intent.op
        check(intent.team == identity.teamId && op.createdBy == identity.userId)
        db.outboxDao().reconcile(id)
        repo.relay.settleTask(identity, claim.taskId, claim.userId, id, op.totalMilli, intent.minutes).getOrThrow()
        db.withTransaction {
            if (db.outboxDao().intents().none { it.id == id }) return@withTransaction
            db.ledgerOpDao().insert(op)
            check(repo.broadcastOp(identity, op, claim.userId).isNotBlank()) { "领取人不在通讯录，待对账" }
            db.taskClaimDao().upsertAll(listOf(claim.copy(
                settledAt = System.currentTimeMillis(), settlementId = id,
                settlementMilli = op.totalMilli, settlementMinutes = intent.minutes
            )))
            db.outboxDao().finishIntent(id)
        }
    }

    suspend fun openTasks(): List<TaskEntity> =
        db.taskDao().all().filter { it.status == TaskStatus.OPEN }

    suspend fun task(id: String): TaskEntity? = db.taskDao().byId(id)
    suspend fun claim(taskId: String, userId: String): TaskClaimEntity? = db.taskClaimDao().byId(taskId, userId)
}
