package com.gongfen.wallet.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface JobDao {
    @Query("SELECT * FROM jobs ORDER BY sortOrder ASC, name ASC")
    fun observe(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs ORDER BY sortOrder ASC, name ASC")
    suspend fun all(): List<JobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: JobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(jobs: List<JobEntity>)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM jobs")
    suspend fun clear()
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: String): WorkSessionEntity?

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC")
    fun observe(): Flow<List<WorkSessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC")
    suspend fun all(): List<WorkSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: WorkSessionEntity)

    @Query("DELETE FROM sessions")
    suspend fun clear()
}

@Dao
interface MemberDao {
    @Query("SELECT * FROM members ORDER BY isAdmin DESC, founder DESC, joinedAt ASC")
    fun observe(): Flow<List<TeamMemberEntity>>

    @Query("SELECT * FROM members")
    suspend fun all(): List<TeamMemberEntity>

    @Query("SELECT * FROM members WHERE userId = :id")
    suspend fun byId(id: String): TeamMemberEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(member: TeamMemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(members: List<TeamMemberEntity>)

    @Query("DELETE FROM members WHERE userId = :userId")
    suspend fun deleteById(userId: String)

    @Query("DELETE FROM members")
    suspend fun clear()
}

@Dao
interface LedgerOpDao {
    @Query("UPDATE ledger_ops SET status = :state, title = :title WHERE kind = 'PAY' AND envelopeId = :mail AND status IN ('QUEUED','DELIVERED')")
    suspend fun delivery(mail: String, state: String, title: String)

    @Query("SELECT * FROM ledger_ops WHERE kind = 'PAY' AND envelopeId = :mail LIMIT 1")
    suspend fun payment(mail: String): LedgerOpEntity?

    @Query("SELECT * FROM ledger_ops ORDER BY occurredAt DESC")
    fun observe(): Flow<List<LedgerOpEntity>>

    @Query("SELECT * FROM ledger_ops ORDER BY occurredAt ASC")
    suspend fun allAsc(): List<LedgerOpEntity>

    @Query("SELECT * FROM ledger_ops WHERE id = :id")
    suspend fun byId(id: String): LedgerOpEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(op: LedgerOpEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(ops: List<LedgerOpEntity>)

    /** 只用于回滚本机自己刚写入、但中转失败的结算流水。 */
    @Query("DELETE FROM ledger_ops WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM ledger_ops")
    suspend fun clear()
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE id = :id AND status = 'PENDING' AND nextAttemptAt <= :now")
    suspend fun pendingById(id: String, now: Long): OutboxEntity?

    @Query("SELECT MIN(nextAttemptAt) FROM outbox WHERE status = 'PENDING'")
    suspend fun nextDue(): Long?

    @Query("UPDATE outbox SET status = 'PENDING', attempts = 0, nextAttemptAt = 0 WHERE status = 'FAILED' AND kind != 'TASK_INTENT'")
    suspend fun retryFailed()

    @Query("SELECT * FROM outbox WHERE status != 'SENT' ORDER BY id")
    suspend fun forBackup(): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE status = 'FAILED'")
    fun failedCount(): Flow<Int>

    @Query("SELECT * FROM outbox WHERE kind = 'TASK_INTENT' AND status IN ('PREPARED','RECONCILE')")
    fun observeIntents(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE kind = 'TASK_INTENT' AND status IN ('PREPARED','RECONCILE')")
    suspend fun intents(): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE id = :id AND kind = 'TASK_INTENT'")
    suspend fun finishIntent(id: String)

    @Query("UPDATE outbox SET status = 'RECONCILE' WHERE id = :id AND kind = 'TASK_INTENT'")
    suspend fun reconcile(id: String)

    @Query("SELECT * FROM outbox WHERE status = 'PENDING' AND nextAttemptAt <= :now ORDER BY CASE WHEN kind = 'RECEIPT' THEN 0 ELSE 1 END, createdAt ASC LIMIT 100")
    suspend fun due(now: Long): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE status = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: OutboxEntity)

    @Update
    suspend fun update(item: OutboxEntity)

    @Query("UPDATE outbox SET status = 'SENT' WHERE id = :id")
    suspend fun markSent(id: String)

    @Query("DELETE FROM outbox")
    suspend fun clear()
}

@Dao
interface InboxDao {
    @Query("SELECT COUNT(*) FROM inbox WHERE envelopeId = :id")
    suspend fun contains(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: InboxEntity)

    @Query("DELETE FROM inbox")
    suspend fun clear()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observe(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun byId(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE status = 'OPEN' ORDER BY createdAt DESC")
    fun observeOpen(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE publisherId = :userId ORDER BY createdAt DESC")
    fun observePublished(userId: String): Flow<List<TaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<TaskEntity>)

    @Query("DELETE FROM tasks")
    suspend fun clear()
}

@Dao
interface TaskClaimDao {
    @Query("DELETE FROM task_claims WHERE taskId = :taskId AND userId = :userId AND claimedAt = :claimedAt AND completedAt = 0 AND settledAt = 0")
    suspend fun removeUnfinished(taskId: String, userId: String, claimedAt: Long)

    @Query("SELECT * FROM task_claims ORDER BY claimedAt DESC")
    fun observe(): Flow<List<TaskClaimEntity>>

    @Query("SELECT * FROM task_claims ORDER BY claimedAt DESC")
    suspend fun all(): List<TaskClaimEntity>

    @Query("SELECT * FROM task_claims WHERE taskId = :taskId AND userId = :userId")
    suspend fun byId(taskId: String, userId: String): TaskClaimEntity?

    @Query("SELECT * FROM task_claims WHERE taskId = :taskId")
    suspend fun forTask(taskId: String): List<TaskClaimEntity>

    @Query("SELECT * FROM task_claims WHERE userId = :userId ORDER BY claimedAt DESC")
    fun observeForUser(userId: String): Flow<List<TaskClaimEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(claims: List<TaskClaimEntity>)

    @Query("DELETE FROM task_claims")
    suspend fun clear()
}
