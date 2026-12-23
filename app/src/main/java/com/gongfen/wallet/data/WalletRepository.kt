package com.gongfen.wallet.data

import android.content.Context
import androidx.room.withTransaction
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.crypto.EnvelopeKinds
import com.gongfen.wallet.relay.RelayClient
import com.gongfen.wallet.timer.TimerSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

class CreditException(val shortfallMilli: Long, val payerName: String) :
    Exception("信用额度不足：$payerName 还差 ${Amounts.format(shortfallMilli)}")

class WalletRepository(
    context: Context,
    val db: WalletDatabase,
    val teamPrefs: TeamPrefs,
    val relay: RelayClient = RelayClient()
) {
    val identityStore = IdentityStore(context.applicationContext)

    val jobs: Flow<List<JobEntity>> = db.jobDao().observe()
    val members: Flow<List<TeamMemberEntity>> = db.memberDao().observe()
    val ledgerOps: Flow<List<LedgerOpEntity>> = db.ledgerOpDao().observe()
    val sessions: Flow<List<WorkSessionEntity>> = db.sessionDao().observe()
    val pendingOutbox: Flow<Int> = db.outboxDao().observePendingCount()

    suspend fun seedDefaultsIfEmpty() {
        if (db.jobDao().all().isEmpty()) {
            Defaults.jobs.forEachIndexed { index, seed ->
                db.jobDao().upsert(
                    JobEntity(
                        name = seed.name,
                        emoji = seed.emoji,
                        rateMilli = seed.rateMilli,
                        rateMinutes = seed.rateMinutes,
                        sortOrder = index
                    )
                )
            }
        }
    }

    /** 老工作费率统一换算成“每 8 小时”口径。 */
    suspend fun normalizeJobUnits() {
        db.jobDao().all().forEach { job ->
            if (job.rateMinutes != 480 && job.rateMinutes > 0) {
                val perDay = job.rateMilli * 480 / job.rateMinutes
                db.jobDao().upsert(job.copy(rateMilli = perDay, rateMinutes = 480))
            }
        }
    }

    suspend fun saveJob(job: JobEntity) = db.jobDao().upsert(job.copy(version = System.currentTimeMillis()))

    suspend fun deleteJob(id: String) = db.jobDao().delete(id)

    /** 普通成员发布/删除工作：先改本地，再广播 JOB，管理员收到后统一更新团队目录。 */
    suspend fun submitJobToAdmin(identity: IdentityData, job: JobEntity?, deletedJobId: String = "") {
        if (identity.isAdmin) return
        val payload = EnvelopePayload(
            jobJson = job?.let { JsonCodec.json.encodeToString(it) }.orEmpty(),
            deletedJobId = deletedJobId,
            note = "工作变更",
            profile = CryptoBox.signedProfile(identity)
        )
        val targets = db.memberDao().all().filter { it.userId != identity.userId && it.encPub.isNotBlank() }
        for (target in targets) {
            val envelope = buildEnvelope(identity, target.userId, target.encPub, EnvelopeKinds.JOB, payload)
            enqueue(envelope, target.userId, EnvelopeKinds.JOB)
        }
    }

    suspend fun allJobs(): List<JobEntity> = db.jobDao().all()

    suspend fun allMembers(): List<TeamMemberEntity> = db.memberDao().all()

    suspend fun member(id: String): TeamMemberEntity? = db.memberDao().byId(id)

    suspend fun saveMember(member: TeamMemberEntity) = db.memberDao().upsert(member)

    suspend fun selfMember(identity: IdentityData): TeamMemberEntity {
        val existing = db.memberDao().byId(identity.userId)
        return existing ?: TeamMemberEntity(
            userId = identity.userId,
            name = identity.name,
            bio = identity.bio,
            encPub = identity.encPub,
            sigPub = identity.sigPub,
            isAdmin = identity.isAdmin,
            joinYear = identity.joinYear,
            joinMonth = identity.joinMonth,
            founder = identity.founder
        ).also { db.memberDao().upsert(it) }
    }

    suspend fun allOps(): List<LedgerOpEntity> = db.ledgerOpDao().allAsc()

    suspend fun balanceMap(): Map<String, Long> = LedgerMath.balances(db.ledgerOpDao().allAsc())

    suspend fun balanceOf(userId: String): Long = LedgerMath.balanceFor(db.ledgerOpDao().allAsc(), userId)

    suspend fun creditLimitOf(userId: String): Long {
        val member = db.memberDao().byId(userId) ?: return 0L
        return Membership.creditLimitMilli(member)
    }

    suspend fun tierOf(userId: String): MemberTier {
        val member = db.memberDao().byId(userId) ?: return MemberTier.NEW
        return Membership.tier(member)
    }

    private suspend fun reservedFor(userId: String): Long = db.outboxDao().intents().sumOf {
            val intent = JsonCodec.json.decodeFromString<SettlementIntent>(it.envelopeJson)
            if (intent.op.createdBy == userId) intent.op.totalMilli else 0L
        }

    suspend fun shortfall(userId: String, delta: Long): Long {
        val balance = balanceOf(userId) - reservedFor(userId)
        val member = db.memberDao().byId(userId) ?: return Long.MAX_VALUE
        return LedgerMath.shortfall(balance, delta, Membership.creditLimitMilli(member))
    }

    /** 余额 + 信用额度，扣掉还没发生的应收应付不算，就是这个人现在还能支配的上限。 */
    suspend fun availableCredit(userId: String): Long {
        val balance = balanceOf(userId) - reservedFor(userId)
        val member = db.memberDao().byId(userId) ?: return balance
        return balance + Membership.creditLimitMilli(member)
    }

    // ---------------- 零和交易 ----------------

    // Save the exact timer and payer order before releasing the active timer.
    suspend fun finishWork(identity: IdentityData, snapshot: TimerSnapshot): WorkSessionEntity {
        require(!identity.isAdmin && snapshot.pointsMilli > 0 && snapshot.payerIds.isNotEmpty())
        val id = "WORK-${identity.teamId}-${identity.userId}-${snapshot.sessionStartedAt}"
        return db.withTransaction {
            db.sessionDao().byId(id)?.let { return@withTransaction it }
            val row = WorkSessionEntity(
                id = id, jobId = snapshot.jobId, jobName = snapshot.jobName, emoji = snapshot.emoji,
                rateMilli = snapshot.rateMilli, rateMinutes = snapshot.rateMinutes,
                payerIdsJson = JsonCodec.json.encodeToString(snapshot.payerIds),
                startedAt = snapshot.sessionStartedAt, endedAt = System.currentTimeMillis(),
                activeMs = snapshot.accumulatedMs, pointsMilli = snapshot.pointsMilli, status = "UNPAID"
            )
            db.sessionDao().upsert(row)
            row
        }
    }

    suspend fun settleWork(identity: IdentityData, id: String): Result<LedgerOpEntity> = runCatching {
        db.withTransaction {
            val row = db.sessionDao().byId(id) ?: error("找不到工时记录")
            check(!identity.isAdmin && id == "WORK-${identity.teamId}-${identity.userId}-${row.startedAt}")
            db.ledgerOpDao().byId(id)?.let { return@withTransaction it }
            check(row.status == "UNPAID" && row.pointsMilli > 0) { "这笔工时已处理" }
            val ids = JsonCodec.json.decodeFromString<List<String>>(row.payerIdsJson)
            check(ids.isNotEmpty() && ids.distinct().size == ids.size && identity.userId !in ids)
            val payers = ids.map { payerId ->
                db.memberDao().byId(payerId)?.takeIf { !it.isAdmin && it.encPub.isNotBlank() }
                    ?: error("付款成员缺失，请同步成员后重试")
            }
            val shares = LedgerMath.split(row.pointsMilli, payers.size)
            val parts = mutableListOf(LedgerParticipant(identity.userId, identity.name, row.pointsMilli))
            payers.forEachIndexed { index, payer ->
                val missing = shortfall(payer.userId, -shares[index])
                if (missing > 0) throw CreditException(missing, payer.name)
                parts.add(LedgerParticipant(payer.userId, payer.name, -shares[index]))
            }
            val op = LedgerOpEntity(
                id = id, kind = "WORK", title = "工时工资 · ${row.jobName}",
                note = "老板：" + payers.joinToString("、") { it.name },
                totalMilli = row.pointsMilli, participantsJson = JsonCodec.encodeParticipants(parts),
                jobName = row.jobName, sessionId = row.id, occurredAt = System.currentTimeMillis(),
                createdBy = identity.userId, status = "SEALED"
            )
            db.sessionDao().upsert(row.copy(status = "EARNED"))
            db.ledgerOpDao().insert(op)
            broadcastOp(identity, op)
            op
        }
    }

    suspend fun createTransfer(
        identity: IdentityData,
        to: TeamMemberEntity,
        amountMilli: Long,
        note: String
    ): Result<LedgerOpEntity> {
        if (identity.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包"))
        if (to.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包，不能收转账"))
        if (amountMilli <= 0) return Result.failure(IllegalArgumentException("金额不对"))
        if (to.userId == identity.userId) return Result.failure(IllegalArgumentException("不能转给自己"))
        val participants = listOf(
            LedgerParticipant(identity.userId, identity.name, -amountMilli),
            LedgerParticipant(to.userId, to.name, amountMilli)
        )
        val op = LedgerOpEntity(
            kind = "PAY",
            title = "转给 ${to.name}",
            note = note,
            totalMilli = amountMilli,
            participantsJson = JsonCodec.encodeParticipants(participants),
            occurredAt = System.currentTimeMillis(),
            createdBy = identity.userId,
            status = "SEALED"
        )
        return runCatching {
            db.withTransaction {
                val missing = shortfall(identity.userId, -amountMilli)
                if (missing > 0) throw CreditException(missing, identity.name)
                val mail = broadcastOp(identity, op, to.userId)
                check(mail.isNotBlank()) { "收款人缺少投递地址" }
                val local = op.copy(envelopeId = mail, status = "QUEUED", title = "待同步 · " + op.title)
                db.ledgerOpDao().insert(local)
                local
            }
        }
    }

    suspend fun createTaskSettlement(
        identity: IdentityData,
        task: TaskEntity,
        claim: TaskClaimEntity,
        actualMinutes: Int,
        amountMilli: Long
    ): Result<LedgerOpEntity> {
        if (identity.isAdmin) return Result.failure(IllegalArgumentException("管理员没有钱包"))
        if (task.publisherId != identity.userId) return Result.failure(IllegalArgumentException("只有发布者能结算"))
        if (claim.taskId != task.id) return Result.failure(IllegalArgumentException("领取记录不匹配"))
        if (claim.userId == identity.userId) return Result.failure(IllegalArgumentException("不能结算自己"))
        if (claim.completedAt <= 0) return Result.failure(IllegalArgumentException("对方还没完成任务"))
        if (claim.settledAt > 0) return Result.failure(IllegalArgumentException("这一单已经结算过了"))
        if (actualMinutes !in 1..task.durationMinutes) return Result.failure(IllegalArgumentException("实际时长要在 1~${task.durationMinutes} 分钟"))
        if (amountMilli <= 0 || amountMilli > task.rewardMilli) {
            return Result.failure(IllegalArgumentException("结算金额要在 0~${Amounts.format(task.rewardMilli)} 之间"))
        }
        val opId = "TASK-${task.id}-${claim.userId}"
        val participants = listOf(
            LedgerParticipant(identity.userId, identity.name, -amountMilli),
            LedgerParticipant(claim.userId, claim.name, amountMilli)
        )
        val op = LedgerOpEntity(
            id = opId,
            kind = "TASK",
            title = "任务结算 · ${task.title}",
            note = "实际 ${actualMinutes} 分钟",
            totalMilli = amountMilli,
            participantsJson = JsonCodec.encodeParticipants(participants),
            jobName = task.title,
            occurredAt = System.currentTimeMillis(),
            createdBy = identity.userId,
            status = "SEALED"
        )
        return runCatching {
            db.withTransaction {
                check(db.ledgerOpDao().byId(opId) == null) { "已经结算" }
                val previous = db.outboxDao().intents().find { it.id == opId }
                if (previous != null) {
                    val intent = JsonCodec.json.decodeFromString<SettlementIntent>(previous.envelopeJson)
                    check(intent.minutes == actualMinutes && intent.op.totalMilli == amountMilli &&
                        intent.team == identity.teamId && intent.op.createdBy == identity.userId) { "上次结算待对账，请勿变更金额或时长" }
                    return@withTransaction intent.op
                }
                val missing = shortfall(identity.userId, -amountMilli)
                if (missing > 0) throw CreditException(missing, identity.name)
                val intent = SettlementIntent(identity.teamId, claim, actualMinutes, op)
                db.outboxDao().upsert(OutboxEntity(id = opId, toUserId = claim.userId,
                    kind = "TASK_INTENT", status = "PREPARED", envelopeJson = JsonCodec.json.encodeToString(intent)))
                op
            }
        }
    }

    internal suspend fun broadcastOp(identity: IdentityData, op: LedgerOpEntity, recipient: String = ""): String {
        var mail = ""
        val opJson = JsonCodec.json.encodeToString(op)
        val targets = db.memberDao().all().filter { it.userId != identity.userId && it.encPub.isNotBlank() }
        val profile = CryptoBox.signedProfile(identity)
        for (target in targets.sortedByDescending { it.userId == recipient }) {
            val payload = EnvelopePayload(
                opJson = opJson,
                note = op.title,
                issuedAt = System.currentTimeMillis(),
                profile = profile
            )
            val envelope = buildEnvelope(identity, target.userId, target.encPub, EnvelopeKinds.LEDGER, payload)
            enqueue(envelope, target.userId, EnvelopeKinds.LEDGER)
            if (target.userId == recipient) mail = envelope.header.id
        }
        return mail
    }

    suspend fun applyIncomingOp(opJson: String): Boolean {
        val op = JsonCodec.json.decodeFromString<LedgerOpEntity>(opJson)
        if (!LedgerMath.valid(op)) return false
        if (op.occurredAt <= teamPrefs.resetAt) return false
        db.ledgerOpDao().insert(op)
        val stored = db.ledgerOpDao().byId(op.id) ?: error("入账失败")
        return stored.participantsJson == op.participantsJson && stored.totalMilli == op.totalMilli &&
            stored.createdBy == op.createdBy && stored.kind == op.kind
    }

    suspend fun applySnapshot(snapshotJson: String): Int {
        val ops = JsonCodec.json.decodeFromString<List<LedgerOpEntity>>(snapshotJson)
        val validOps = ops.filter { LedgerMath.valid(it) && it.occurredAt > teamPrefs.resetAt }
        db.ledgerOpDao().insertAll(validOps)
        return validOps.size
    }

    suspend fun snapshotJson(): String =
        JsonCodec.json.encodeToString(db.ledgerOpDao().allAsc().map { op ->
            if (op.kind == "PAY" && op.envelopeId.isNotBlank())
                op.copy(status = "SEALED", envelopeId = "", title = op.title.substringAfter(" · "))
            else op
        })

    suspend fun clearAllBalances(identity: IdentityData): Result<Unit> = runCatching {
        if (!identity.isAdmin) error("只有管理员能清空")
        val now = System.currentTimeMillis()
        db.withTransaction {
            db.ledgerOpDao().clear()
            db.sessionDao().clear()
            db.outboxDao().clear()
            db.inboxDao().clear()
        }
        teamPrefs.resetAt = now
        val targets = db.memberDao().all().filter { it.userId != identity.userId && it.encPub.isNotBlank() }
        for (target in targets) {
            val payload = EnvelopePayload(
                resetAt = now,
                note = "工会余额数据已清零",
                issuedAt = now,
                profile = CryptoBox.signedProfile(identity)
            )
            val envelope = buildEnvelope(identity, target.userId, target.encPub, EnvelopeKinds.RESET, payload)
            enqueue(envelope, target.userId, EnvelopeKinds.RESET)
        }
    }

    suspend fun applyReset(resetAt: Long) {
        if (resetAt <= teamPrefs.resetAt) return
        db.withTransaction {
            db.ledgerOpDao().clear()
            db.sessionDao().clear()
            db.outboxDao().clear()
            db.inboxDao().clear()
        }
        teamPrefs.resetAt = resetAt
    }

    // ---------------- 目录 ----------------

    suspend fun catalogSnapshot(): CatalogPayload {
        val jobs = db.jobDao().all().map {
            JobSnapshot(it.id, it.name, it.emoji, it.rateMilli, it.rateMinutes, it.enabled, it.sortOrder)
        }
        val members = db.memberDao().all().map {
            MemberSnapshot(
                userId = it.userId,
                name = it.name,
                bio = it.bio,
                encPub = it.encPub,
                sigPub = it.sigPub,
                isAdmin = it.isAdmin,
                joinYear = it.joinYear,
                joinMonth = it.joinMonth,
                founder = it.founder
            )
        }
        return CatalogPayload(
            version = MonoStamp.next(),
            currencyName = teamPrefs.pointsName,
            jobs = jobs,
            members = members,
            resetAt = teamPrefs.resetAt,
            pointsName = teamPrefs.pointsName,
            pointsCode = teamPrefs.pointsCode,
            teamName = teamPrefs.teamName,
            coverImage = teamPrefs.coverImage,
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun catalogJson(): String = JsonCodec.json.encodeToString(catalogSnapshot())

    private val catalogLock = kotlinx.coroutines.sync.Mutex()

    // Only the admin-only relay catalog can request removals. An invite cannot.
    internal suspend fun mergeDirectory(identity: IdentityData, payload: CatalogPayload, fromRelay: Boolean): Boolean {
        if (payload.version <= teamPrefs.cloudVersion) return false
        val incomingIds = payload.members.map { it.userId }.toSet()
        db.withTransaction {
            db.jobDao().upsertAll(
                payload.jobs.map {
                    JobEntity(it.id, it.name, it.emoji, it.rateMilli, it.rateMinutes, it.enabled, it.sortOrder, payload.version)
                }
            )
            for (snapshot in payload.members) {
                val local = db.memberDao().byId(snapshot.userId)
                db.memberDao().upsert(
                    TeamMemberEntity(
                        userId = snapshot.userId,
                        name = snapshot.name,
                        bio = snapshot.bio,
                        encPub = snapshot.encPub,
                        sigPub = snapshot.sigPub,
                        isAdmin = snapshot.isAdmin,
                        // 加入时间：谁有值用谁，快照里是 0 而本地有，就保本地。
                        joinYear = if (snapshot.joinYear > 0) snapshot.joinYear else local?.joinYear ?: 0,
                        joinMonth = if (snapshot.joinMonth in 1..12) snapshot.joinMonth else local?.joinMonth ?: 0,
                        founder = snapshot.founder || (local?.founder ?: false),
                        color = local?.color ?: "#07C160",
                        joinedAt = local?.joinedAt ?: System.currentTimeMillis(),
                        lastSeen = local?.lastSeen ?: System.currentTimeMillis()
                    )
                )
            }
            if (fromRelay) {
                for (id in payload.removedMemberIds) {
                    if (id != identity.userId && id != identity.adminId && id !in incomingIds) {
                        db.memberDao().deleteById(id)
                    }
                }
            }
        }
        return true
    }

    suspend fun applyCatalog(identity: IdentityData, plainJson: String, fromRelay: Boolean = false): Boolean =
        catalogLock.withLock { runCatching { applyNewCatalog(identity, plainJson, fromRelay) }.getOrDefault(false) }

    private suspend fun applyNewCatalog(identity: IdentityData, plainJson: String, fromRelay: Boolean): Boolean {
        val payload = JsonCodec.json.decodeFromString<CatalogPayload>(plainJson)
        if (!mergeDirectory(identity, payload, fromRelay)) return true
        if (payload.resetAt > teamPrefs.resetAt) applyReset(payload.resetAt)
        val newTeamName = MergeRules.pick(
            local = teamPrefs.teamName,
            localVersion = teamPrefs.teamNameStamp,
            remote = payload.teamName,
            remoteVersion = payload.version
        )
        if (newTeamName != teamPrefs.teamName) {
            teamPrefs.putStamped("team_name", newTeamName, payload.version)
        }

        val incomingPoints = payload.pointsName.ifBlank { payload.currencyName }
        val newPointsName = MergeRules.pick(
            local = teamPrefs.pointsName,
            localVersion = teamPrefs.pointsNameStamp,
            remote = incomingPoints,
            remoteVersion = payload.version
        )
        if (newPointsName != teamPrefs.pointsName) {
            teamPrefs.putStamped("points_name", newPointsName, payload.version)
        }
        // 加入码：云端有值且更新才覆盖，本地为空才补
        if (payload.pointsCode.isNotBlank()) {
            teamPrefs.pointsCode = payload.pointsCode
        }

        // 背景图：允许"云端删除"传播，但本地刚改过的不接受覆盖
        val incomingCoverIsNewer = payload.version > teamPrefs.coverStamp
        if (incomingCoverIsNewer) {
            teamPrefs.putStamped("cover_image", payload.coverImage, payload.version)
        }


        selfMember(identity)
        normalizeJobUnits()
        // IdentityData 里的 teamName / pointsName 只是"当前社区"的一份拷贝，
        // 必须拿合并后的 prefs 回写，否则下次 reload() 又会把旧值灌回 prefs。
        identityStore.save(
            identity.copy(
                teamName = teamPrefs.teamName,
                pointsName = teamPrefs.pointsName,
                pointsCode = teamPrefs.pointsCode,
                catalogVersion = maxOf(identity.catalogVersion, payload.version)
            )
        )
        teamPrefs.cloudVersion = maxOf(teamPrefs.cloudVersion, payload.version)
        return true
    }

    suspend fun uploadCatalog(identity: IdentityData): Result<Unit> {
        // 先把当前要上传的内容打个版本号，和 payload 保持一致。
        val json = catalogJson()
        val version = JsonCodec.json.decodeFromString<CatalogPayload>(json).version
        val aad = "gongfen-catalog-v1:${identity.teamId}"
        val ciphertext = CryptoBox.symmetricSeal(identity.teamKey, json, aad)
        return relay.putCatalog(identity, ciphertext, version).onSuccess {
            // 上传成功 = 这个版本已经是云端最新的，本地可以安心接受它
            teamPrefs.cloudVersion = maxOf(teamPrefs.cloudVersion, version)
            identityStore.save(
                identity.copy(
                    catalogVersion = version,
                    teamName = teamPrefs.teamName,
                    pointsName = teamPrefs.pointsName,
                    pointsCode = teamPrefs.pointsCode
                )
            )
        }
    }

    suspend fun downloadCatalog(identity: IdentityData): Result<Boolean> =
        relay.getCatalog(identity).mapCatching { ciphertext ->
            val aad = "gongfen-catalog-v1:${identity.teamId}"
            val plain = CryptoBox.symmetricOpen(identity.teamKey, ciphertext, aad)
                ?: error("工作目录解密失败")
            applyCatalog(identity, plain, fromRelay = true)
        }

    suspend fun buildInvite(identity: IdentityData, requestedCode: String? = null): Pair<String, InvitePayload> {
        val code = requestedCode?.let(PointsRules::normalizeCode)?.takeIf { it.isNotBlank() }
            ?: teamPrefs.pointsCode.takeIf { it.isNotBlank() }
            ?: PointsRules.randomCode()
        val pointsName = teamPrefs.pointsName
        val invite = CryptoBox.signInvite(identity, catalogJson(), relay.baseUrl(identity), pointsName, code)
        return code to invite
    }

    suspend fun publishPoints(identity: IdentityData, name: String, code: String): Result<Unit> {
        if (!identity.isAdmin) return Result.failure(IllegalStateException("只有管理员能改积分设置"))
        val normalizedName = PointsRules.normalizeName(name)
        val normalizedCode = PointsRules.normalizeCode(code)
        if (!PointsRules.validName(normalizedName)) return Result.failure(IllegalArgumentException("积分名称要 2~20 个字"))
        if (!PointsRules.validCode(normalizedCode)) return Result.failure(IllegalArgumentException("加入码要 8 位字母或数字"))
        val oldName = teamPrefs.pointsName
        val oldCode = teamPrefs.pointsCode
        // 打时间戳，防止上传成功前拉到的旧目录把新积分名盖回去
        teamPrefs.putStamped("points_name", normalizedName, MonoStamp.next())
        teamPrefs.pointsCode = normalizedCode
        val signed = CryptoBox.signInvite(identity, catalogJson(), relay.baseUrl(identity), normalizedName, normalizedCode)
        val result = relay.putPoints(identity, normalizedName, normalizedCode, JsonCodec.json.encodeToString(signed))
        if (result.isFailure) {
            teamPrefs.pointsName = oldName
            teamPrefs.pointsCode = oldCode
            val raw = result.exceptionOrNull()?.message.orEmpty()
            val friendly = when {
                raw.contains("积分名称已被占用") -> "积分名称已被占用，换一个"
                raw.contains("积分编号已被占用") -> "加入码已被占用，换一个"
                raw.contains("加入码已被占用") -> "加入码已被占用，换一个"
                else -> raw.ifBlank { "发布积分设置失败" }
            }
            return Result.failure(IllegalStateException(friendly))
        }
        identityStore.save(identity.copy(teamName = teamPrefs.teamName, pointsName = normalizedName, pointsCode = normalizedCode))
        uploadCatalog(identity)
        backup(identity)
        return Result.success(Unit)
    }

    // ---------------- 备份 ----------------

    private val backupLock = kotlinx.coroutines.sync.Mutex()
    private var lastBackup: ByteArray? = null

    suspend fun backup(identity: IdentityData, automatic: Boolean = false): Result<Unit> = runCatching {
        backupLock.lock()
        try {
            val bundle = db.withTransaction { BackupBundle(
                identity = identity,
                jobs = db.jobDao().all().map {
                    JobSnapshot(it.id, it.name, it.emoji, it.rateMilli, it.rateMinutes, it.enabled, it.sortOrder)
                },
                members = db.memberDao().all(),
                ledgerOps = db.ledgerOpDao().allAsc(),
                sessions = db.sessionDao().all(),
                tasks = db.taskDao().all(),
                taskClaims = db.taskClaimDao().all(),
                pendingMail = db.outboxDao().forBackup(),
                resetAt = teamPrefs.resetAt
            ) }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
                JsonCodec.json.encodeToString(bundle.copy(createdAt = 0L)).toByteArray()
            )
            if (automatic && digest.contentEquals(lastBackup)) return@runCatching Unit
            val blob = CryptoBox.encryptWithRecoveryCode(
                identity.recoveryCode,
                identity.userId,
                JsonCodec.json.encodeToString(bundle)
            )
            relay.putBackup(identity, blob).getOrThrow()
            lastBackup = digest
        } finally {
            backupLock.unlock()
        }
    }

    /**
     * 用备份覆盖本地。
     *
     * 恢复成功后必须把 prefs 也一起改回来并打时间戳，
     * 否则下一次 applyCatalog 又会拿云端的旧值把刚恢复的社区名盖掉。
     */
    suspend fun restoreFromBundle(bundle: BackupBundle) {
        db.withTransaction {
            db.jobDao().clear()
            db.memberDao().clear()
            db.ledgerOpDao().clear()
            db.sessionDao().clear()
            db.outboxDao().clear()
            db.inboxDao().clear()
            db.taskDao().clear()
            db.taskClaimDao().clear()
            db.jobDao().upsertAll(
                bundle.jobs.map {
                    JobEntity(
                        id = it.id,
                        name = it.name,
                        emoji = it.emoji,
                        rateMilli = it.rateMilli,
                        rateMinutes = it.rateMinutes,
                        enabled = it.enabled,
                        sortOrder = it.sortOrder
                    )
                }
            )
            db.memberDao().upsertAll(bundle.members)
            db.ledgerOpDao().insertAll(bundle.ledgerOps)
            db.sessionDao().upsertAllSessions(bundle.sessions)
            db.taskDao().upsertAll(bundle.tasks)
            db.taskClaimDao().upsertAll(bundle.taskClaims)
            bundle.pendingMail.forEach { item ->
                db.outboxDao().upsert(if (item.status == "FAILED" || item.status == "PENDING")
                    item.copy(status = "PENDING", attempts = 0, nextAttemptAt = 0L) else item)
            }
        }
        teamPrefs.teamName = bundle.identity.teamName
        teamPrefs.pointsCode = bundle.identity.pointsCode
        teamPrefs.pointsName = bundle.identity.pointsName
        teamPrefs.resetAt = bundle.resetAt
    }

    private suspend fun SessionDao.upsertAllSessions(sessions: List<WorkSessionEntity>) {
        sessions.forEach { upsert(it) }
    }

    // ---------------- 信封 / 同步 ----------------

    fun buildEnvelope(
        identity: IdentityData,
        to: String,
        toEncPub: String,
        kind: String,
        payload: EnvelopePayload
    ): Envelope = CryptoBox.seal(identity, toEncPub, to, kind, JsonCodec.json.encodeToString(payload))

    suspend fun enqueue(envelope: Envelope, to: String, kind: String) {
        db.outboxDao().upsert(
            OutboxEntity(
                id = envelope.header.id,
                toUserId = to,
                kind = kind,
                envelopeJson = JsonCodec.json.encodeToString(envelope)
            )
        )
    }

    suspend fun snapshotTargets(): List<TeamMemberEntity> =
        db.memberDao().all().filter { it.encPub.isNotBlank() }

    suspend fun announceJoin(identity: IdentityData) {
        if (identity.adminEncPub.isBlank()) return
        val payload = EnvelopePayload(
            note = "加入 ${identity.teamName}",
            joinYear = identity.joinYear,
            joinMonth = identity.joinMonth,
            profile = CryptoBox.signedProfile(identity)
        )
        val envelope = buildEnvelope(identity, identity.adminId, identity.adminEncPub, EnvelopeKinds.JOIN, payload)
        enqueue(envelope, identity.adminId, EnvelopeKinds.JOIN)
    }

    suspend fun broadcastProfile(identity: IdentityData) {
        val payload = EnvelopePayload(
            note = "档案更新",
            profile = CryptoBox.signedProfile(identity),
            issuedAt = System.currentTimeMillis()
        )
        val targets = db.memberDao().all().filter { it.userId != identity.userId && it.encPub.isNotBlank() }
        for (target in targets) {
            val envelope = buildEnvelope(identity, target.userId, target.encPub, EnvelopeKinds.PROFILE, payload)
            enqueue(envelope, target.userId, EnvelopeKinds.PROFILE)
        }
    }

    suspend fun updateMemberFromProfile(profile: ProfileRecord): TeamMemberEntity {
        val existing = db.memberDao().byId(profile.userId)
        val member = TeamMemberEntity(
            userId = profile.userId,
            name = profile.name,
            bio = profile.bio,
            encPub = profile.encPub,
            sigPub = profile.sigPub,
            isAdmin = existing?.isAdmin ?: (profile.role == "ADMIN"),
            joinYear = profile.joinYear,
            joinMonth = profile.joinMonth,
            founder = existing?.founder ?: false
        )
        db.memberDao().upsert(member)
        return member
    }

    suspend fun markInbox(envelopeId: String, kind: String): Boolean {
        val exists = db.inboxDao().contains(envelopeId) > 0
        if (!exists) db.inboxDao().insert(InboxEntity(envelopeId, kind = kind))
        return !exists
    }

    private val deliveryLocks = Array(32) { kotlinx.coroutines.sync.Mutex() }

    suspend fun deliver(identity: IdentityData, id: String, fast: Boolean = false): Boolean? {
        val lock = deliveryLocks[id.hashCode() and 31]
        lock.lock()
        try {
            val item = db.outboxDao().pendingById(id, System.currentTimeMillis()) ?: return null
            val envelope = runCatching { JsonCodec.json.decodeFromString<Envelope>(item.envelopeJson) }.getOrNull()
            if (envelope != null && envelope.header.teamId == identity.teamId &&
                envelope.header.from == identity.userId &&
                relay.sendMail(identity, item.toUserId, envelope).isSuccess) {
                markOutboxSent(id)
                return true
            }
            if (!fast) retryOutbox(item)
            return false
        } finally {
            lock.unlock()
        }
    }

    suspend fun outboxDue(): List<OutboxEntity> = db.outboxDao().due(System.currentTimeMillis())

    suspend fun markOutboxSent(id: String) = db.withTransaction {
        db.outboxDao().markSent(id)
        updateDelivery(id, null)
    }

    suspend fun updateDelivery(id: String, sender: String?) {
        if (id.isBlank()) return
        val payment = db.ledgerOpDao().payment(id) ?: return
        val peer = payment.participants().singleOrNull { it.deltaMilli > 0 } ?: return
        if (sender != null && sender != peer.userId) return
        val state = if (sender == null) "DELIVERED" else "CONFIRMED"
        val label = if (sender == null) "已投递中转" else "对方已确认"
        db.ledgerOpDao().delivery(id, state, "$label · 转给 ${peer.name}")
    }

    suspend fun retryOutbox(item: OutboxEntity) {
        val attempts = item.attempts + 1
        db.outboxDao().update(
            item.copy(
                attempts = attempts,
                nextAttemptAt = System.currentTimeMillis() + minOf(3600_000L, 15_000L shl minOf(attempts, 7)),
                status = if (attempts >= 20) "FAILED" else "PENDING"
            )
        )
    }

    suspend fun clearAllLocal() {
        db.withTransaction {
            db.jobDao().clear()
            db.memberDao().clear()
            db.ledgerOpDao().clear()
            db.sessionDao().clear()
            db.outboxDao().clear()
            db.inboxDao().clear()
            db.taskDao().clear()
            db.taskClaimDao().clear()
        }
        identityStore.clear()
    }
}
