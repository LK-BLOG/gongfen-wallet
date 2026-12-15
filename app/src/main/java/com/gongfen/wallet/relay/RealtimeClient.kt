package com.gongfen.wallet.relay

import android.content.Context
import com.gongfen.wallet.data.IdentityData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

class RealtimeClient(
    private val context: Context,
    private val relay: RelayClient,
    private val identityProvider: () -> IdentityData?
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: WebSocket? = null
    private var loop: Job? = null
    private var active = false

    fun start() {
        if (active) return
        active = true
        loop = scope.launch {
            while (active && isActive) {
                val identity = identityProvider() ?: break
                connectOnce(identity)
                delay(8_000)
            }
        }
    }

    fun stop() {
        active = false
        loop?.cancel()
        loop = null
        socket?.close(1000, "app paused")
        socket = null
    }

    private suspend fun connectOnce(identity: IdentityData) {
        val request = runCatching { relay.wsRequest(identity) }.getOrNull() ?: return
        val latch = kotlinx.coroutines.CompletableDeferred<Unit>()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // 连上后立刻补一次同步，避免漏消息。
                SyncScheduler.requestImmediate(context)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                SyncScheduler.requestImmediate(context)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!latch.isCompleted) latch.complete(Unit)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!latch.isCompleted) latch.complete(Unit)
            }
        })
        socket = ws
        latch.await()
        socket = null
    }
}
