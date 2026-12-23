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
    private val signals = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var receiver: Job? = null
    private var socket: WebSocket? = null
    private var loop: Job? = null
    private var active = false

    fun start() {
        if (active) return
        active = true
        receiver = scope.launch {
            for (signal in signals) {
                val result = runCatching { SyncEngine(context).sync(mailOnly = true) }.getOrNull()
                if (!isActive) break
                if (result == null || result.error != null) {
                    SyncScheduler.requestImmediate(context)
                } else if (result.received >= 100) {
                    signals.trySend(Unit)
                }
            }
        }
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
        receiver?.cancel()
        receiver = null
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
                signals.trySend(Unit)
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
