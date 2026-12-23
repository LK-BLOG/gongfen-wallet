package com.gongfen.wallet.ui

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gongfen.wallet.BuildConfig
import com.gongfen.wallet.WalletApp
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.crypto.EnvelopeKinds
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.BackupBundle
import com.gongfen.wallet.data.CreditException
import com.gongfen.wallet.data.EnvelopePayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.InvitePayload
import com.gongfen.wallet.data.JobEntity
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.LedgerMath
import com.gongfen.wallet.data.LedgerOpEntity
import com.gongfen.wallet.data.MemberTier
import com.gongfen.wallet.data.Membership
import com.gongfen.wallet.data.PointsRules
import com.gongfen.wallet.data.TaskClaimEntity
import com.gongfen.wallet.data.TaskEntity
import com.gongfen.wallet.data.TaskRules
import com.gongfen.wallet.data.TaskStatus
import com.gongfen.wallet.data.TeamMemberEntity
import com.gongfen.wallet.data.WorkSessionEntity
import com.gongfen.wallet.relay.SyncEngine
import com.gongfen.wallet.relay.SyncScheduler
import com.gongfen.wallet.timer.TimerSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class R {
    HOME, JOBS, WORKFLOW, WORKLOG, BALANCE_STATS, COMMUNITIES, TIMER, ME, RECEIVE, SCAN, TRANSFER, SUCCESS,
    LEDGER, MEMBERS, COMMUNITY_PROFILE, PROFILE, TEAM_SETTINGS, SECURITY, RESTORE, SETTINGS
}

data class Route(val r: R, val arg: String = "")

data class SuccessInfo(val title: String, val amountMilli: Long, val peer: String, val note: String)

class WalletViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as WalletApp).container
    private val repo = container.repository
    private val taskRepo = container.taskRepository
    private val appPrefs = com.gongfen.wallet.data.AppPrefs(app)
    val timerStore = container.timer.store

    private val _identity = MutableStateFlow(repo.identityStore.load())
    val identity: StateFlow<IdentityData?> = _identity.asStateFlow()

    val jobs: StateFlow<List<JobEntity>> = repo.jobs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val members: StateFlow<List<TeamMemberEntity>> = repo.members.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val ledgerOps: StateFlow<List<LedgerOpEntity>> = repo.ledgerOps.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val sessions: StateFlow<List<WorkSessionEntity>> = repo.sessions.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val failedCount = repo.db.outboxDao().failedCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val holds = repo.db.outboxDao().observeIntents().map { rows ->
        rows.map { com.gongfen.wallet.data.JsonCodec.json.decodeFromString<com.gongfen.wallet.data.SettlementIntent>(it.envelopeJson).op }
            .groupBy { it.createdBy }.mapValues { entry -> entry.value.sumOf { it.totalMilli } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val pendingOutbox: StateFlow<Int> = repo.pendingOutbox.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val tasks: StateFlow<List<TaskEntity>> = taskRepo.tasks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val taskClaims: StateFlow<List<TaskClaimEntity>> = taskRepo.claims.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val balances: StateFlow<Map<String, Long>> = ledgerOps.map { LedgerMath.balances(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val myBalance: StateFlow<Long> = balances.map { it[_identity.value?.userId].orZero() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    val myMember: StateFlow<TeamMemberEntity?> = members.map { list -> list.firstOrNull { it.userId == _identity.value?.userId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val myTier: StateFlow<MemberTier> = myMember.map { member ->
        member?.let { Membership.tier(it) } ?: MemberTier.NEW
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MemberTier.NEW)

    val myCreditLimit: StateFlow<Long> = myTier.map { Membership.creditLimitMilli(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    private val _currencyName = MutableStateFlow(repo.teamPrefs.pointsName)
    val currencyName: StateFlow<String> = _currencyName.asStateFlow()

    private val _pointsCode = MutableStateFlow(repo.teamPrefs.pointsCode)
    val pointsCode: StateFlow<String> = _pointsCode.asStateFlow()

    private val _coverImage = MutableStateFlow(repo.teamPrefs.coverImage)
    val coverImage: StateFlow<String> = _coverImage.asStateFlow()

    private val _teamName = MutableStateFlow(repo.teamPrefs.teamName)
    val teamName: StateFlow<String> = _teamName.asStateFlow()

    private val _timer = MutableStateFlow(timerStore.snapshot())
    val timer: StateFlow<TimerSnapshot> = _timer.asStateFlow()

    /**
     * UI 侧只订阅活跃时的计时状态。以前是无条件 while(true){delay(200)} 轮询，
     * 5 秒查一次成员表、10 秒刷一次 prefs，切到后台还在转。现在：
     * - 计时中：200ms 一刷（要秒数）
     * - 暂停/空闲：1s 一刷
     * - 页面不可见：WhileSubscribed 5 秒后自动停
     */
    val timerUi: StateFlow<TimerSnapshot> = flow {
        while (true) {
            val snap = timerStore.snapshot()
            emit(snap)
            delay(if (snap.running && !snap.paused) 200L else 1_000L)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), timerStore.snapshot())

    /** 计时中的信用预警：跟着 timerUi 跑，不再单开一条死循环。 */
    init {
        viewModelScope.launch {
            timerUi.collect { snap ->
                _timer.value = snap
                checkCreditWarning(snap)
            }
        }
    }

    private val _stack = MutableStateFlow<List<Route>>(emptyList())
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val toast = _toast.asSharedFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _invite = MutableStateFlow<Pair<String, InvitePayload>?>(null)
    val invite: StateFlow<Pair<String, InvitePayload>?> = _invite.asStateFlow()

    private val _recovery = MutableStateFlow<String?>(null)
    val recovery: StateFlow<String?> = _recovery.asStateFlow()

    private val _success = MutableStateFlow<SuccessInfo?>(null)
    val success: StateFlow<SuccessInfo?> = _success.asStateFlow()

    private val _creditError = MutableStateFlow<String?>(null)
    val creditError: StateFlow<String?> = _creditError.asStateFlow()

    private val _restart = MutableStateFlow(false)
    val restart: StateFlow<Boolean> = _restart.asStateFlow()

    private val _darkMode = MutableStateFlow(appPrefs.darkMode)
    val darkMode: StateFlow<Boolean> = _darkMode.asStateFlow()

    fun setDarkMode(enabled: Boolean) {
        appPrefs.darkMode = enabled
        _darkMode.value = enabled
    }

    fun joinCommunity(code: String) {
        if (timerStore.snapshot().running) { snack("请先结束计时，未付款的工时会保留"); return }
        val current = _identity.value
        if (current == null) {
            snack("先完成首次加入")
            return
        }
        val normalized = PointsRules.normalizeCode(code)
        if (!PointsRules.validCode(normalized)) {
            snack("加入码格式不对")
            return
        }
        viewModelScope.launch {
            _loading.value = true
            try {
                val raw = repo.relay.getInvite(normalized).getOrThrow()
                val invite = JsonCodec.json.decodeFromString<InvitePayload>(raw)
                if (!CryptoBox.verifyInvite(invite)) error("邀请签名不对")
                if (current.memberships.any { it.teamId == invite.teamId }) {
                    switchCommunity(invite.teamId)
                    return@launch
                }
                val switched = repo.identityStore.addMembership(invite) ?: error("保存社区失败")
                val targetPrefs = com.gongfen.wallet.data.TeamPrefs(getApplication(), invite.teamId)
                targetPrefs.teamName = invite.teamName
                targetPrefs.pointsName = invite.pointsName.ifBlank { "工分" }
                targetPrefs.pointsCode = invite.pointsCode
                targetPrefs.pendingInviteJson = raw
                targetPrefs.pendingJoinAnnounce = true
                val app = getApplication<WalletApp>()
                if (app.openCommunity(switched.teamId)) {
                    _restart.value = true
                } else {
                    snack("切换新社区失败")
                }
            } catch (e: Exception) {
                snack(e.message ?: "加入社区失败")
            } finally {
                _loading.value = false
            }
        }
    }

    fun switchCommunity(teamId: String) {
        if (timerStore.snapshot().running) { snack("请先结束计时，未付款的工时会保留"); return }
        val app = getApplication<WalletApp>()
        if (app.openCommunity(teamId)) {
            getApplication<Application>().getSharedPreferences("navigation", 0).edit()
                .putBoolean("resume_workflow", _stack.value.any { it.r == R.WORKFLOW }).apply()
            _restart.value = true
        } else snack("切换社区失败")
    }

    fun consumeRestart() {
        _restart.value = false
    }

    init {
        val current = _identity.value
        if (current != null) {
            _stack.value = listOf(Route(
                if (getApplication<Application>().getSharedPreferences("navigation", 0)
                    .getBoolean("resume_workflow", false)) R.WORKFLOW else R.HOME
            ))
            getApplication<Application>().getSharedPreferences("navigation", 0).edit().remove("resume_workflow").apply()
            SyncScheduler.requestImmediate(app)
            viewModelScope.launch {
                // 新社区第一次打开：先用邀请里的加密目录建本地成员/工作数据。
                val pendingInvite = repo.teamPrefs.pendingInviteJson
                if (pendingInvite.isNotBlank()) {
                    runCatching {
                        val invite = JsonCodec.json.decodeFromString<InvitePayload>(pendingInvite)
                        repo.applyCatalog(current, invite.catalogJson)
                    }
                    repo.teamPrefs.pendingInviteJson = ""
                }
                // 旧库升级会清空本地表；先从加密目录恢复工作和成员，避免升级后变空壳。
                if (repo.allJobs().isEmpty() || repo.allMembers().isEmpty()) {
                    if (current.isAdmin) runCatching { repo.downloadCatalog(current) }
                    repo.seedDefaultsIfEmpty()
                }
                repo.normalizeJobUnits()
                // 迁移后管理员/成员行可能缺失；补上自己的成员行，避免后面报“成员不存在”。
                repo.selfMember(current)
                if (repo.teamPrefs.pendingJoinAnnounce) {
                    runCatching {
                        repo.relay.register(current, CryptoBox.recoveryHash(current.recoveryCode)).getOrThrow()
                        repo.announceJoin(current)
                    }
                    repo.teamPrefs.pendingJoinAnnounce = false
                    SyncScheduler.requestImmediate(getApplication())
                }
                reload()
                if (current.isAdmin) refreshInvite(false)
            }
        }
    }

    val isAdmin: Boolean get() = _identity.value?.isAdmin == true

    fun snack(message: String) {
        _toast.tryEmit(message)
    }

    fun clearCreditError() {
        _creditError.value = null
    }

    /**
     * 从磁盘重读身份，然后把当前显示状态同步过去。
     *
     * 原来的 bug：这里无条件用 IdentityData 里的 teamName / pointsName 反写 teamPrefs。
     * 但 IdentityData 那份往往是"上次打开时"的快照，比 prefs 旧，于是每次 reload()
     * 都把刚改好的新名字灌回旧名字。现在只做反向：prefs 是本地权威，IdentityData 跟着 prefs 走。
     */
    private fun reload() {
        val stored = repo.identityStore.load()
        if (stored != null) {
            // prefs 没值（新装/老版本）才用 IdentityData 兜底，绝不覆盖已有值
            if (repo.teamPrefs.teamName.isBlank()) repo.teamPrefs.teamName = stored.teamName
            if (repo.teamPrefs.pointsName.isBlank()) repo.teamPrefs.pointsName = stored.pointsName
            if (repo.teamPrefs.pointsCode.isBlank()) repo.teamPrefs.pointsCode = stored.pointsCode
            val consistent = stored.copy(
                teamName = repo.teamPrefs.teamName,
                pointsName = repo.teamPrefs.pointsName,
                pointsCode = repo.teamPrefs.pointsCode
            )
            if (consistent != stored) repo.identityStore.save(consistent)
            _identity.value = consistent
        } else {
            _identity.value = null
        }
        _currencyName.value = repo.teamPrefs.pointsName
        _teamName.value = repo.teamPrefs.teamName
        _pointsCode.value = repo.teamPrefs.pointsCode
        _coverImage.value = repo.teamPrefs.coverImage
    }

    // ---------------- 导航 ----------------

    fun push(route: Route) {
        _stack.value = _stack.value + route
    }

    fun pop() {
        val s = _stack.value
        if (s.size > 1) _stack.value = s.dropLast(1)
    }

    fun popToRoot() {
        _stack.value = _stack.value.take(1)
    }

    fun canGoBack(): Boolean = _stack.value.size > 1

    fun selectTab(route: Route) {
        _stack.value = listOf(route)
        _success.value = null
    }

    fun goHome() {
        _stack.value = listOf(Route(R.HOME))
    }

    // ---------------- 引导 ----------------

    fun createAdmin(name: String, teamName: String, pointsName: String = "工分", pointsCode: String = PointsRules.randomCode(8)) {
        if (name.isBlank()) {
            snack("先填名字")
            return
        }
        if (!PointsRules.validName(pointsName)) {
            snack("积分名称要 2~20 个字")
            return
        }
        if (!PointsRules.validCode(pointsCode)) {
            snack("加入码要 8 位字母或数字")
            return
        }
        viewModelScope.launch {
            _loading.value = true
            try {
                val identity = repo.identityStore.createAdmin(
                    name.trim(), teamName.trim(), BuildConfig.RELAY_URL, 0, 0,
                    PointsRules.normalizeName(pointsName), PointsRules.normalizeCode(pointsCode)
                )
                repo.identityStore.save(identity)
                repo.seedDefaultsIfEmpty()
                val teamPrefs = com.gongfen.wallet.data.TeamPrefs(getApplication(), identity.teamId)
                teamPrefs.teamName = identity.teamName
                teamPrefs.pointsName = identity.pointsName
                teamPrefs.pointsCode = identity.pointsCode
                repo.teamPrefs.teamName = identity.teamName
                repo.teamPrefs.pointsName = identity.pointsName
                repo.teamPrefs.pointsCode = identity.pointsCode
                repo.selfMember(identity)
                _identity.value = identity
                _recovery.value = identity.recoveryCode
                runCatching {
                    repo.relay.register(identity, CryptoBox.recoveryHash(identity.recoveryCode)).getOrThrow()
                    repo.publishPoints(identity, identity.pointsName, identity.pointsCode).getOrThrow()
                    repo.backup(identity).getOrThrow()
                    refreshInvite(false)
                }.onFailure { snack("本地已创建，联网后到团队设置刷新加入码：${it.message?.take(50)}") }
                reload()
                _stack.value = listOf(Route(R.HOME))
            } finally {
                _loading.value = false
            }
        }
    }

    fun joinWithCode(name: String, code: String) {
        if (name.isBlank()) {
            snack("先填名字")
            return
        }
        val normalized = PointsRules.normalizeCode(code)
        if (!PointsRules.validCode(normalized)) {
            snack("加入码格式不对，要 8 位字母或数字")
            return
        }
        viewModelScope.launch {
            _loading.value = true
            try {
                val raw = repo.relay.getInvite(normalized).getOrThrow()
                val invite = JsonCodec.json.decodeFromString<InvitePayload>(raw)
                if (!CryptoBox.verifyInvite(invite)) error("邀请签名不对")
                joinWithInvite(name, invite)
            } catch (e: Exception) {
                snack(if (e.message?.contains("404") == true) "加入码不存在" else (e.message ?: "加入失败"))
            } finally {
                _loading.value = false
            }
        }
    }

    fun joinWithQrText(name: String, text: String) {
        viewModelScope.launch {
            _loading.value = true
            try {
                val payload = decodePayload(text)
                val invite = JsonCodec.json.decodeFromString<InvitePayload>(payload)
                if (!CryptoBox.verifyInvite(invite)) error("邀请码签名不对")
                joinWithInvite(name, invite)
            } catch (e: Exception) {
                snack(e.message ?: "邀请码解析失败")
            } finally {
                _loading.value = false
            }
        }
    }

    fun joinWithScanned(name: String, text: String) {
        val code = com.gongfen.wallet.data.InviteLinks.codeOf(text)
        if (code != null) joinWithCode(name, code)
        else if (text.startsWith("gongfen://invite")) joinWithQrText(name, text)
        else snack("这不是加入码")
    }

    private suspend fun joinWithInvite(name: String, invite: InvitePayload) {
        val identity = repo.identityStore.createEmployee(name.trim(), invite, invite.relayUrl.ifBlank { BuildConfig.RELAY_URL }, 0, 0)
        repo.identityStore.save(identity)
        val teamPrefs = com.gongfen.wallet.data.TeamPrefs(getApplication(), identity.teamId)
        teamPrefs.teamName = invite.teamName
        teamPrefs.pointsName = invite.pointsName.ifBlank { "工分" }
        teamPrefs.pointsCode = invite.pointsCode
        repo.teamPrefs.teamName = invite.teamName
        repo.teamPrefs.pointsName = invite.pointsName.ifBlank { repo.teamPrefs.pointsName }
        repo.teamPrefs.pointsCode = invite.pointsCode.ifBlank { repo.teamPrefs.pointsCode }
        runCatching { repo.applyCatalog(identity, invite.catalogJson) }
        repo.selfMember(identity)
        repo.saveMember(
            TeamMemberEntity(
                userId = invite.adminId,
                name = invite.adminName,
                encPub = invite.adminEncPub,
                sigPub = invite.adminSigPub,
                isAdmin = true
            )
        )
        _recovery.value = identity.recoveryCode
        val joinPayload = EnvelopePayload(
            note = "加入 ${identity.teamName}",
            joinYear = 0,
            joinMonth = 0,
            profile = CryptoBox.signedProfile(identity)
        )
        val joinEnvelope = repo.buildEnvelope(identity, invite.adminId, invite.adminEncPub, EnvelopeKinds.JOIN, joinPayload)
        repo.enqueue(joinEnvelope, invite.adminId, EnvelopeKinds.JOIN)
        runCatching {
            repo.relay.register(identity, CryptoBox.recoveryHash(identity.recoveryCode)).getOrThrow()
            repo.backup(identity).getOrThrow()
            SyncScheduler.requestImmediate(getApplication())
        }.onFailure { snack("已加入，联网后自动上报：${it.message?.take(50)}") }
        reload()
        _stack.value = listOf(Route(R.HOME))
    }

    fun dismissRecovery() {
        _recovery.value = null
    }

    fun restoreAccount(userId: String, code: String, onDone: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            _loading.value = true
            try {
                val blob = runCatching { repo.relay.getBackup(userId.trim()).getOrThrow() }
                    .getOrElse { error("云端没有这个用户 ID 的备份，或网络失败：${it.message?.take(60)}") }
                val plain = CryptoBox.decryptWithRecoveryCode(code.trim(), userId.trim(), blob)
                    ?: error("恢复码不对，或不是这个用户 ID 的恢复码")
                val bundle = runCatching { JsonCodec.json.decodeFromString<BackupBundle>(plain) }
                    .getOrElse { error("备份格式不兼容（旧版备份解析失败）：${it.message?.take(60)}") }
                val restored = bundle.identity.normalized()
                require(restored.userId == userId.trim() && restored.teamId == bundle.identity.teamId)
                val snapshots = mutableListOf(bundle)
                for (m in restored.memberships.filter { it.teamId != restored.teamId }) {
                    val extra = repo.relay.getBackup(restored.userId, m.teamId)
                    if (extra.exceptionOrNull()?.message?.startsWith("HTTP 404:") == true) continue
                    val decoded = CryptoBox.decryptWithRecoveryCode(code.trim(), restored.userId, extra.getOrThrow())
                        ?: error("无法解密其他社区备份")
                    val other = JsonCodec.json.decodeFromString<BackupBundle>(decoded)
                    // Legacy servers return the same snapshot for any query.
                    if (other.identity.teamId == restored.teamId) continue
                    require(other.identity.userId == restored.userId && other.identity.teamId == m.teamId)
                    snapshots.add(other)
                }
                val app = getApplication<WalletApp>()
                val primary = restored.memberships.first().teamId
                for (snapshot in snapshots) {
                    val team = snapshot.identity.teamId
                    val name = com.gongfen.wallet.communityDatabaseName(team, primary)
                    val db = if (name == container.database.openHelper.databaseName) container.database
                        else com.gongfen.wallet.data.WalletDatabase.create(app, name)
                    try {
                        val target = com.gongfen.wallet.data.WalletRepository(app, db,
                            com.gongfen.wallet.data.TeamPrefs(app, team))
                        target.restoreFromBundle(snapshot)
                        target.selfMember(snapshot.identity)
                    } finally {
                        if (db !== container.database) db.close()
                    }
                }
                repo.identityStore.save(restored)
                check(app.openCommunity(restored.teamId))
                onDone(true, "已恢复 ${snapshots.size} 个社区的备份")
                _restart.value = true
            } catch (e: Exception) {
                onDone(false, e.message ?: "恢复失败")
            } finally {
                _loading.value = false
            }
        }
    }

    // ---------------- 计时 / 工资 ----------------

    private var warnedSession = 0L

    private suspend fun checkCreditWarning(snap: TimerSnapshot) {
        if (!snap.running || snap.paused || snap.pointsMilli <= 0) return
        if (warnedSession == snap.sessionStartedAt) return
        val payers = snap.payerIds.mapNotNull { id -> members.value.firstOrNull { it.userId == id && !it.isAdmin } }
        if (payers.isEmpty()) return
        val shares = com.gongfen.wallet.data.LedgerMath.split(snap.pointsMilli, payers.size)
        val balances = this.balances.value
        for ((index, payer) in payers.withIndex()) {
            val available = balances.getOrDefault(payer.userId, 0L) + creditLimit(payer) - (holds.value[payer.userId] ?: 0L)
            val share = shares[index]
            // 可用额度只剩 10% 以内就预警并暂停，避免结算时才炸。
            if (share >= available * 9 / 10 || available <= 0) {
                warnedSession = snap.sessionStartedAt
                container.timer.pause()
                _timer.value = timerStore.snapshot()
                CreditAlert.playWarning(getApplication())
                _creditError.value = "${payer.name} 快付不起了：可用额度约 ${Amounts.format(available)}，本次需分摊 ${Amounts.format(share)}。已暂停并保留工时，结算时会核对额度。"
                return
            }
        }
    }

    fun startTimer(job: JobEntity, payerIds: List<String>) {
        if (isAdmin) {
            snack("管理员没有钱包，不能打工")
            return
        }
        if (_timer.value.running) {
            snack("已经在计时了")
            return
        }
        val identity = _identity.value ?: return
        val valid = payerIds.filter { it != identity.userId }
        if (valid.isEmpty()) {
            snack("至少选一个老板来发工资")
            return
        }
        container.timer.start(job, valid)
        warnedSession = 0L
        _timer.value = timerStore.snapshot()
        SoundFx.play(getApplication(), Sfx.START)
        push(Route(R.TIMER))
    }

    fun pauseTimer() {
        container.timer.pause()
        _timer.value = timerStore.snapshot()
        SoundFx.play(getApplication(), Sfx.PAUSE)
    }

    fun resumeTimer() {
        container.timer.resume()
        _timer.value = timerStore.snapshot()
        SoundFx.play(getApplication(), Sfx.RESUME)
    }

    private val settlingWork = java.util.concurrent.atomic.AtomicBoolean()
    private val paying = java.util.concurrent.atomic.AtomicBoolean()

    fun stopTimer() {
        val identity = _identity.value ?: return
        val snap = timerStore.snapshot()
        if (!snap.running) return
        if (snap.pointsMilli <= 0) {
            container.timer.stop()
            _timer.value = timerStore.snapshot()
            snack("时长为 0，已取消")
            return
        }
        if (!settlingWork.compareAndSet(false, true)) return
        viewModelScope.launch {
            val row = runCatching { repo.finishWork(identity, snap) }.getOrElse {
                snack("保存失败，计时仍保留，请重试")
                return@launch
            }
            container.timer.stop()
            _timer.value = timerStore.snapshot()
            warnedSession = 0L
            _stack.value = listOf(Route(R.JOBS))
            paySavedWork(identity, row)
        }.invokeOnCompletion { settlingWork.set(false) }
    }

    fun retryWork(row: WorkSessionEntity) {
        val identity = _identity.value ?: return
        if (!settlingWork.compareAndSet(false, true)) return
        viewModelScope.launch {
            paySavedWork(identity, row)
        }.invokeOnCompletion { settlingWork.set(false) }
    }

    private suspend fun paySavedWork(identity: IdentityData, row: WorkSessionEntity) {
        repo.settleWork(identity, row.id)
            .onSuccess {
                snack("工时已结算 · ${Amounts.format(row.pointsMilli)} ${_currencyName.value}")
                SyncScheduler.requestImmediate(getApplication())
            }
            .onFailure {
                snack("已保留待结算工时 · " + (it.message ?: "请稍后重试"))
            }
    }

    // ---------------- 转账 ----------------

    fun pay(toUserId: String, amountMilli: Long, note: String) {
        val identity = _identity.value ?: return
        if (identity.isAdmin) {
            snack("管理员没有钱包")
            return
        }
        val member = members.value.firstOrNull { it.userId == toUserId } ?: return
        if (member.isAdmin) {
            snack("管理员没有钱包，不能收转账")
            return
        }
        if (amountMilli <= 0) {
            snack("金额不对")
            return
        }
        if (!paying.compareAndSet(false, true)) return
        viewModelScope.launch {
            val result = repo.createTransfer(identity, member, amountMilli, note.trim())
            val error = result.exceptionOrNull()
            if (error is CreditException) {
                CreditAlert.playDenied(getApplication())
                _creditError.value = "你的信用额度不够，还差 ${Amounts.format(error.shortfallMilli)} ${_currencyName.value}。"
                return@launch
            }
            if (error != null) {
                snack(error.message ?: "转账失败")
                SoundFx.play(getApplication(), Sfx.ERROR)
                return@launch
            }
            _stack.value = listOf(Route(R.HOME))
            val mail = result.getOrThrow().envelopeId
            SyncScheduler.requestImmediate(getApplication())
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { repo.deliver(identity, mail, fast = true) }
            }
            snack("已在本机记账，待同步 · 转给 ${member.name}")
        }.invokeOnCompletion { paying.set(false) }
    }

    // ---------------- 管理 ----------------

    fun saveJob(job: JobEntity) {
        viewModelScope.launch {
            repo.saveJob(job)
            val identity = _identity.value ?: return@launch
            if (identity.isAdmin) {
                runCatching {
                    repo.uploadCatalog(identity).getOrThrow()
                    repo.backup(identity)
                    SyncScheduler.requestImmediate(getApplication())
                }.onFailure { snack("保存了，但同步失败：${it.message?.take(40)}") }
                snack("工作已保存")
            } else {
                repo.submitJobToAdmin(identity, job)
                SyncScheduler.requestImmediate(getApplication())
                snack("工作已在本地发布，已提交管理员同步")
            }
            reload()
            SoundFx.play(getApplication(), Sfx.COIN)
        }
    }

    fun refreshTasks(showError: Boolean = false) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            taskRepo.refresh(identity)
                .onFailure { if (showError) snack("任务刷新失败：${it.message?.take(50)}") }
        }
    }

    fun publishTask(title: String, durationMinutes: Int, rewardMilli: Long, requiredPeople: Int) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            _loading.value = true
            val result = taskRepo.publish(identity, title, durationMinutes, rewardMilli, requiredPeople)
            _loading.value = false
            val error = result.exceptionOrNull()
            when {
                error is CreditException -> {
                    CreditAlert.playWarning(getApplication())
                    _creditError.value = "发布者信用额度不够发这个任务：还差 ${Amounts.format(error.shortfallMilli)} ${_currencyName.value}。任务没有发布。"
                }
                error != null -> snack(error.message ?: "发布失败")
                else -> {
                    SoundFx.play(getApplication(), Sfx.SUCCESS)
                    snack("任务已发布")
                }
            }
        }
    }

    fun claimTask(taskId: String) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            taskRepo.claim(identity, taskId)
                .onSuccess {
                    SoundFx.play(getApplication(), Sfx.COIN)
                    snack("已领取")
                }
                .onFailure { snack(it.message ?: "领取失败") }
        }
    }

    fun releaseTask(claim: TaskClaimEntity) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            taskRepo.release(identity, claim)
                .onSuccess { snack("已放弃任务，名额已释放") }
                .onFailure { snack(it.message ?: "放弃失败，请刷新任务") }
        }
    }

    fun completeTask(taskId: String) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            taskRepo.complete(identity, taskId)
                .onSuccess {
                    SoundFx.play(getApplication(), Sfx.SUCCESS)
                    snack("已标记完成，等发布者结算")
                }
                .onFailure { snack(it.message ?: "操作失败") }
        }
    }

    fun settleTask(taskId: String, claimantId: String, actualMinutes: Int, amountMilli: Long) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            _loading.value = true
            val result = taskRepo.settle(identity, taskId, claimantId, actualMinutes, amountMilli)
            _loading.value = false
            val error = result.exceptionOrNull()
            when {
                error is CreditException -> {
                    CreditAlert.playDenied(getApplication())
                    _creditError.value = "你的信用额度不够结这一单：还差 ${Amounts.format(error.shortfallMilli)} ${_currencyName.value}。" +
                        "请补足额度后重试。任务没有变动。"
                }
                error != null -> {
                    SoundFx.play(getApplication(), Sfx.ERROR)
                    snack(error.message ?: "结算失败")
                }
                else -> {
                    SoundFx.play(getApplication(), Sfx.SUCCESS)
                    snack("已结算 ${Amounts.format(amountMilli)} ${_currencyName.value}")
                }
            }
        }
    }

    fun cancelTask(taskId: String) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            repo.relay.cancelTask(identity, taskId)
                .onSuccess { taskRepo.refresh(identity); snack("任务已撤回") }
                .onFailure { snack(it.message ?: "撤回失败") }
        }
    }

    fun deleteJob(id: String) {
        viewModelScope.launch {
            repo.deleteJob(id)
            val identity = _identity.value ?: return@launch
            if (identity.isAdmin) {
                runCatching { repo.uploadCatalog(identity) }
            } else {
                repo.submitJobToAdmin(identity, null, id)
                SyncScheduler.requestImmediate(getApplication())
            }
            reload()
            SoundFx.play(getApplication(), Sfx.PAUSE)
        }
    }

    fun saveCurrencyName(name: String) {
        savePointsName(name)
    }

    fun savePointsName(name: String) {
        val code = _pointsCode.value.ifBlank { PointsRules.randomCode(8) }
        savePointsConfig(name, code)
    }

    fun saveCommunityCover(base64Jpeg: String) {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        viewModelScope.launch {
            _loading.value = true
            // 打时间戳，防止上传成功前拉到的旧目录把背景改回去
            repo.teamPrefs.putStamped("cover_image", base64Jpeg, com.gongfen.wallet.data.MergeRules.localWriteStamp())
            _coverImage.value = base64Jpeg
            val result = runCatching {
                repo.uploadCatalog(identity).getOrThrow()
                repo.backup(identity)
                refreshInvite(false)
            }
            _loading.value = false
            if (result.isSuccess) snack(if (base64Jpeg.isBlank()) "已移除社区背景" else "社区背景已保存")
            else {
                snack("背景已本地保存，联网后自动同步：${result.exceptionOrNull()?.message?.take(40)}")
                SyncScheduler.requestImmediate(getApplication())
            }
        }
    }

    fun saveCommunityName(name: String) {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        val clean = name.trim()
        if (clean.length !in 2..20) {
            snack("社区名称要 2~20 个字")
            return
        }
        viewModelScope.launch {
            _loading.value = true
            // 先落 prefs 并打时间戳：这样在云端上传成功之前，
            // 任何时候拉到的旧目录都盖不掉这个名字。
            val stamp = com.gongfen.wallet.data.MergeRules.localWriteStamp()
            repo.teamPrefs.putStamped("team_name", clean, stamp)
            _teamName.value = clean
            val updatedIdentity = identity.copy(
                teamName = clean,
                memberships = identity.memberships.map {
                    if (it.teamId == identity.teamId) it.copy(teamName = clean) else it
                }
            )
            repo.identityStore.save(updatedIdentity)
            _identity.value = updatedIdentity
            val result = runCatching {
                // uploadCatalog 会把 prefs 里的新名字打进目录并推上去
                repo.uploadCatalog(updatedIdentity).getOrThrow()
                repo.backup(updatedIdentity)
            }
            if (result.isSuccess) {
                refreshInvite(false)
                reload()
                snack("社区名称已改为 $clean，已同步到所有成员")
            } else {
                snack("社区名已本地保存，联网后自动同步：${result.exceptionOrNull()?.message?.take(40)}")
                SyncScheduler.requestImmediate(getApplication())
            }
            _loading.value = false
        }
    }

    fun savePointsConfig(name: String, code: String) {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        val normalizedName = PointsRules.normalizeName(name)
        val normalizedCode = PointsRules.normalizeCode(code)
        if (!PointsRules.validName(normalizedName)) {
            snack("积分名称要 2~20 个字")
            return
        }
        if (!PointsRules.validCode(normalizedCode)) {
            snack("加入码要 8 位字母或数字")
            return
        }
        viewModelScope.launch {
            _loading.value = true
            val result = repo.publishPoints(identity, normalizedName, normalizedCode)
            _loading.value = false
            if (result.isSuccess) {
                reload()
                refreshInvite(false)
                snack("积分设置已保存：${normalizedName} · ${normalizedCode}")
            } else {
                snack(result.exceptionOrNull()?.message ?: "保存失败")
            }
        }
    }

    fun saveMemberMeta(member: TeamMemberEntity, joinYear: Int, joinMonth: Int, founder: Boolean) {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        viewModelScope.launch {
            val updated = member.copy(joinYear = joinYear, joinMonth = joinMonth, founder = founder)
            repo.saveMember(updated)
            if (updated.userId == identity.userId) {
                repo.identityStore.save(identity.copy(joinYear = joinYear, joinMonth = joinMonth, founder = founder))
            }
            runCatching { repo.uploadCatalog(identity).getOrThrow(); repo.backup(identity) }
            reload()
            snack("成员信息已更新")
        }
    }

    fun saveSelfProfile(name: String, bio: String, joinYear: Int, joinMonth: Int) {
        val identity = _identity.value ?: return
        if (name.isBlank()) {
            snack("名字不能空")
            return
        }
        val updated = if (identity.isAdmin) {
            identity.copy(name = name.trim(), bio = bio.trim().take(120))
        } else {
            identity.copy(
                name = name.trim(),
                bio = bio.trim().take(120),
                joinYear = joinYear,
                joinMonth = joinMonth
            )
        }
        repo.identityStore.save(updated)
        _identity.value = updated
        viewModelScope.launch {
            val existing = repo.member(updated.userId)
            val profile = existing ?: TeamMemberEntity(updated.userId, updated.name, founder = updated.founder)
            repo.saveMember(
                profile.copy(
                    name = updated.name,
                    bio = updated.bio,
                    encPub = updated.encPub,
                    sigPub = updated.sigPub,
                    isAdmin = updated.isAdmin,
                    joinYear = updated.joinYear,
                    joinMonth = updated.joinMonth
                )
            )
            runCatching {
                repo.relay.register(updated, CryptoBox.recoveryHash(updated.recoveryCode))
                if (updated.isAdmin) repo.uploadCatalog(updated).getOrThrow()
                repo.broadcastProfile(updated)
                repo.backup(updated)
            }
            reload()
            snack("档案已保存")
        }
    }

    fun saveMemberProfile(member: TeamMemberEntity, name: String, bio: String, joinYear: Int, joinMonth: Int, founder: Boolean) {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        if (name.isBlank()) {
            snack("名字不能空")
            return
        }
        viewModelScope.launch {
            val updated = member.copy(
                name = name.trim(),
                bio = bio.trim().take(120),
                joinYear = joinYear,
                joinMonth = joinMonth,
                founder = founder
            )
            repo.saveMember(updated)
            var catalogIdentity = identity
            if (updated.userId == identity.userId) {
                val self = identity.copy(name = updated.name, bio = updated.bio, joinYear = joinYear, joinMonth = joinMonth, founder = founder)
                repo.identityStore.save(self)
                _identity.value = self
                catalogIdentity = self
                runCatching { repo.broadcastProfile(self) }
            }
            runCatching { repo.uploadCatalog(catalogIdentity).getOrThrow(); repo.backup(catalogIdentity) }
            reload()
            snack("档案已保存")
        }
    }

    fun profileNeedsSetup(): Boolean = !isAdmin && (_identity.value?.joinYear ?: 0) <= 0

    fun clearAllBalances() {
        val identity = _identity.value ?: return
        if (!identity.isAdmin) return
        viewModelScope.launch {
            _loading.value = true
            val result = repo.clearAllBalances(identity)
            if (result.isSuccess) {
                runCatching { repo.uploadCatalog(identity).getOrThrow(); repo.backup(identity) }
                reload()
                snack("工会余额和流水已全部清零，账号保留")
                SyncScheduler.requestImmediate(getApplication())
            } else {
                snack("清理失败：${result.exceptionOrNull()?.message?.take(40)}")
            }
            _loading.value = false
        }
    }

    fun updateName(name: String) {
        val identity = _identity.value ?: return
        if (name.isBlank()) return
        val updated = identity.copy(name = name.trim())
        repo.identityStore.save(updated)
        _identity.value = updated
        viewModelScope.launch {
            repo.selfMember(updated)
            runCatching {
                repo.relay.register(updated, CryptoBox.recoveryHash(updated.recoveryCode))
                repo.backup(updated)
            }
            snack("名字已更新")
        }
    }

    fun updateRelay(url: String) {
        val identity = _identity.value ?: return
        val address = url.trim().trimEnd('/')
        val parsed = android.net.Uri.parse(address)
        if (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank() ||
            !parsed.userInfo.isNullOrEmpty() || !parsed.query.isNullOrEmpty() ||
            !parsed.fragment.isNullOrEmpty() || !parsed.path.isNullOrEmpty()) {
            snack("请输入完整服务器地址，例如 http://192.168.1.100:8788")
            return
        }
        if (parsed.scheme == "http" && BuildConfig.BUILD_TYPE != "local") {
            snack("此安装包仅支持 HTTPS；局域网 HTTP 请使用本地测试版")
            return
        }
        val updated = identity.copy(relayUrl = address)
        repo.identityStore.save(updated)
        _identity.value = updated
        snack("服务器地址已保存，请同步验证连接")
    }

    fun soundEnabled(): Boolean = repo.teamPrefs.soundEnabled
    fun soundVolume(): Float = repo.teamPrefs.soundVolume
    fun vibrationEnabled(): Boolean = repo.teamPrefs.vibrationEnabled

    fun setSoundEnabled(enabled: Boolean) {
        repo.teamPrefs.soundEnabled = enabled
        if (enabled) SoundFx.play(getApplication(), Sfx.COIN)
    }

    fun setSoundVolume(value: Float) {
        repo.teamPrefs.soundVolume = value
    }

    fun setVibrationEnabled(enabled: Boolean) {
        repo.teamPrefs.vibrationEnabled = enabled
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            val identity = _identity.value ?: return@launch
            _loading.value = true
            runCatching { repo.downloadCatalog(identity) }
            reload()
            _loading.value = false
            snack("目录已刷新")
        }
    }

    fun refreshInvite(showToast: Boolean = true) {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            runCatching {
                if (repo.teamPrefs.pointsCode.isBlank()) {
                    repo.teamPrefs.pointsCode = PointsRules.randomCode(8)
                }
                if (identity.isAdmin) {
                    repo.publishPoints(identity, repo.teamPrefs.pointsName, repo.teamPrefs.pointsCode).getOrThrow()
                }
                val (code, invite) = repo.buildInvite(identity)
                repo.relay.putInvite(identity, code, JsonCodec.json.encodeToString(invite)).getOrThrow()
                _invite.value = code to invite
            }.onFailure {
                _invite.value = null
                if (showToast) snack("加入码发布失败：${it.message?.take(50)}")
            }
        }
    }

    private val _syncing = MutableStateFlow(false)
    val syncing = _syncing.asStateFlow()
    fun syncNow() {
        if (!_syncing.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                repo.db.outboxDao().retryFailed()
                val result = SyncEngine(getApplication()).sync()
                snack(if (result.error != null) "同步失败：${result.error}" else "发出 ${result.sent} · 收到 ${result.received}")
                reload()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                snack("暂时无法同步，请稍后重试")
            } finally {
                _syncing.value = false
            }
        }
    }

    fun backupNow() {
        val identity = _identity.value ?: return
        viewModelScope.launch {
            _loading.value = true
            val result = repo.backup(identity)
            _loading.value = false
            snack(if (result.isSuccess) "加密备份已上传" else "备份失败：${result.exceptionOrNull()?.message?.take(50)}")
        }
    }

    fun clearAllLocal(onDone: () -> Unit) {
        viewModelScope.launch {
            repo.clearAllLocal()
            _identity.value = null
            _stack.value = emptyList()
            onDone()
        }
    }

    fun payout(toMember: TeamMemberEntity) {
        // 保留给未来直接工资单，当前工资由计时结算统一产生。
        _success.value = SuccessInfo("发给 ${toMember.name}", 0, toMember.name, "")
    }

    // ---------------- 展示 ----------------

    fun memberTier(member: TeamMemberEntity): MemberTier = Membership.tier(member)
    fun creditLimit(member: TeamMemberEntity): Long = Membership.creditLimitMilli(member)
    fun balanceOf(userId: String): Long = balances.value.getOrDefault(userId, 0L)
    fun myRank(): Int {
        val userId = _identity.value?.userId ?: return 0
        if (isAdmin) return 0
        val sorted = members.value.filter { !it.isAdmin }.sortedBy { balanceOf(it.userId) }
        return sorted.indexOfFirst { it.userId == userId } + 1
    }

    fun leaderboard(): List<Pair<TeamMemberEntity, Long>> =
        members.value.filter { !it.isAdmin }.map { it to balanceOf(it.userId) }.sortedBy { it.second }

    fun recentOps(limit: Int = 5): List<LedgerOpEntity> = ledgerOps.value.take(limit)

    fun shortfallFor(userId: String, delta: Long): Long {
        val member = members.value.firstOrNull { it.userId == userId } ?: return Long.MAX_VALUE
        return LedgerMath.shortfall(balanceOf(userId), delta, creditLimit(member))
    }

    fun csv(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        return buildString {
            appendLine("时间,类型,标题,总额,参与人,备注")
            ledgerOps.value.forEach { op ->
                val participants = op.participants().joinToString(" | ") {
                    "${it.name}:${Amounts.format(it.deltaMilli)}"
                }
                appendLine(
                    listOf(
                        fmt.format(Date(op.occurredAt)), op.kind, op.title,
                        Amounts.format(op.totalMilli), participants, op.note.replace(",", "，")
                    ).joinToString(",")
                )
            }
        }
    }

    fun fmtDate(ts: Long): String = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(ts))

    fun profileQrText(): String = _identity.value?.let { com.gongfen.wallet.data.PayLinks.qr(it.userId) }.orEmpty()

    fun inviteQrText(): String {
        val code = _invite.value?.first ?: return ""
        return com.gongfen.wallet.data.InviteLinks.qr(code)
    }

    private fun decodePayload(text: String): String {
        val encoded = when {
            text.startsWith("gongfen://profile?d=") -> text.removePrefix("gongfen://profile?d=")
            text.startsWith("gongfen://invite?d=") -> text.removePrefix("gongfen://invite?d=")
            else -> error("不是工分记二维码")
        }
        return String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), StandardCharsets.UTF_8)
    }

    fun handleScan(text: String, onMember: (TeamMemberEntity) -> Unit) {        viewModelScope.launch {
            try {
                if (text.startsWith("gongfen://invite")) {
                    snack("这是加入邀请码，请在“我的”里换新号加入")
                    return@launch
                }
                val payId = com.gongfen.wallet.data.PayLinks.userIdOf(text)
                if (payId != null) {
                    val cached = members.value.firstOrNull { it.userId == payId }
                    if (cached != null && cached.encPub.isNotBlank()) {
                        onMember(cached)
                        return@launch
                    }
                    val profile = repo.relay.getProfile(payId).getOrThrow()
                    if (!CryptoBox.verifyProfile(profile)) error("对方签名无效")
                    if (profile.teamId != _identity.value?.teamId) error("不是山居工会的人")
                    val member = TeamMemberEntity(
                        userId = profile.userId,
                        name = profile.name,
                        bio = profile.bio,
                        encPub = profile.encPub,
                        sigPub = profile.sigPub,
                        isAdmin = profile.role == "ADMIN"
                    )
                    repo.saveMember(member)
                    SoundFx.play(getApplication(), Sfx.COIN)
                    onMember(member)
                    return@launch
                }
                snack("不认识的二维码")
            } catch (e: Exception) {
                snack(e.message ?: "扫不出来")
            }
        }
    }

    private fun Long?.orZero(): Long = this ?: 0L
}
