package com.gongfen.wallet

import android.app.Application
import android.content.Context
import com.gongfen.wallet.data.CrashLogger
import com.gongfen.wallet.data.IdentityStore
import com.gongfen.wallet.data.TeamPrefs
import com.gongfen.wallet.data.WalletDatabase
import com.gongfen.wallet.data.WalletRepository
import com.gongfen.wallet.data.TaskRepository
import com.gongfen.wallet.relay.RealtimeClient
import com.gongfen.wallet.relay.SyncScheduler
import com.gongfen.wallet.timer.TimerController
import com.gongfen.wallet.timer.TimerStore

class WalletApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        container = AppContainer(this)
        SyncScheduler.schedulePeriodic(this)
        if (container.identityStore.load() != null) {
            SyncScheduler.requestImmediate(this)
        }
    }

    fun openCommunity(teamId: String): Boolean {
        val switched = IdentityStore(this).switchTo(teamId) ?: return false
        // 旧容器里的 DB / 实时连接 / Work 都要一起收掉，否则每切一次社区就多一个
        // Room 连接 + 一条 WebSocket 长连接，切几次就开始漏电漏内存。
        runCatching { container.close() }
        container = AppContainer(this)
        SyncScheduler.requestImmediate(this)
        return switched.teamId == teamId
    }
}

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val identityStore: IdentityStore = IdentityStore(appContext)
    private val active = identityStore.load()
    private val primaryTeam = active?.memberships?.firstOrNull()?.teamId
    private val dbName = communityDatabaseName(active?.teamId, primaryTeam)
    val database: WalletDatabase = WalletDatabase.create(appContext, dbName)
    val teamPrefs: TeamPrefs = TeamPrefs(appContext, active?.teamId.orEmpty())
    val repository: WalletRepository = WalletRepository(appContext, database, teamPrefs)
    val taskRepository: TaskRepository = TaskRepository(repository)
    val timer: TimerController = TimerController(appContext, TimerStore(appContext), repository, identityStore)
    val realtime: RealtimeClient = RealtimeClient(appContext, repository.relay) { identityStore.load() }

    fun close() {
        realtime.stop()
        runCatching { database.close() }
    }
}

internal fun communityDatabaseName(teamId: String?, primaryTeam: String?): String =
    if (teamId == null || teamId == primaryTeam) "gongfen_wallet.db" else "gongfen_wallet_${teamId}.db"
