package com.gongfen.wallet.relay

import com.gongfen.wallet.BuildConfig
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.data.AckBody
import com.gongfen.wallet.data.BlobBody
import com.gongfen.wallet.data.Envelope
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.InviteBody
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.MailList
import com.gongfen.wallet.data.MailPost
import com.gongfen.wallet.data.ProfileRecord
import com.gongfen.wallet.data.RegisterBody
import com.gongfen.wallet.data.RelayMail
import com.gongfen.wallet.data.StringResult
import com.gongfen.wallet.data.TeamCatalogBody
import com.gongfen.wallet.data.CreateTaskBody
import com.gongfen.wallet.data.PointsBody
import com.gongfen.wallet.data.SettleTaskBody
import com.gongfen.wallet.data.TaskBoardSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class RelayClient {
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder()
                .header("ngrok-skip-browser-warning", "1")
                .build())
        }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun baseUrl(identity: IdentityData?): String =
        (identity?.relayUrl?.takeIf { it.isNotBlank() } ?: BuildConfig.RELAY_URL).trimEnd('/')

    private fun url(identity: IdentityData?, path: String): String = baseUrl(identity) + path

    suspend fun register(identity: IdentityData, recoveryHash: String): Result<Unit> = post(
        identity,
        "/v1/register",
        JsonCodec.json.encodeToString(
            RegisterBody(
                userId = identity.userId,
                teamId = identity.teamId,
                name = identity.name,
                role = identity.role,
                encPub = identity.encPub,
                sigPub = identity.sigPub,
                token = identity.mailboxToken,
                recoveryHash = recoveryHash,
                profile = JsonCodec.json.encodeToString(CryptoBox.signedProfile(identity))
            )
        ),
        auth = false
    ).map { }

    suspend fun sendMail(identity: IdentityData, to: String, envelope: Envelope): Result<String> {
        val body = JsonCodec.json.encodeToString(MailPost(to = to, envelope = envelope))
        return post(identity, "/v1/mail", body).map { envelope.header.id }
    }

    suspend fun fetchMail(identity: IdentityData): Result<List<RelayMail>> =
        get(identity, "/v1/mail").mapCatching {
            JsonCodec.json.decodeFromString<MailList>(it).messages
        }

    suspend fun ack(identity: IdentityData, ids: List<String>, rejected: List<String> = emptyList()): Result<Unit> {
        if (ids.isEmpty() && rejected.isEmpty()) return Result.success(Unit)
        return post(identity, "/v1/ack", JsonCodec.json.encodeToString(AckBody(ids, rejected))).map { }
    }

    suspend fun putCatalog(identity: IdentityData, ciphertext: String, version: Long): Result<Unit> =
        put(
            identity,
            "/v1/team/${identity.teamId}/catalog",
            JsonCodec.json.encodeToString(TeamCatalogBody(ciphertext, version))
        ).map { }

    suspend fun getCatalog(identity: IdentityData): Result<String> =
        get(identity, "/v1/team/${identity.teamId}/catalog").mapCatching {
            JsonCodec.json.decodeFromString<TeamCatalogBody>(it).ciphertext
        }

    suspend fun putPoints(identity: IdentityData, name: String, code: String, invite: String): Result<Unit> =
        put(
            identity,
            "/v1/team/${identity.teamId}/points",
            JsonCodec.json.encodeToString(PointsBody(name, code, invite))
        ).map { }

    suspend fun fetchTasks(identity: IdentityData): Result<TaskBoardSnapshot> =
        get(identity, "/v1/tasks").mapCatching {
            JsonCodec.json.decodeFromString<TaskBoardSnapshot>(it)
        }

    suspend fun createTask(identity: IdentityData, taskId: String, ciphertext: String, requiredPeople: Int): Result<Unit> =
        post(
            identity,
            "/v1/tasks",
            JsonCodec.json.encodeToString(CreateTaskBody(taskId, ciphertext, requiredPeople))
        ).map { }

    suspend fun claimTask(identity: IdentityData, taskId: String): Result<Unit> =
        post(identity, "/v1/tasks/$taskId/claim", "{}").map { }

    suspend fun releaseTask(identity: IdentityData, taskId: String, claimedAt: Long): Result<Unit> =
        post(identity, "/v1/tasks/$taskId/release", JsonCodec.json.encodeToString(mapOf("claimedAt" to claimedAt))).map { }

    suspend fun completeTask(identity: IdentityData, taskId: String): Result<Unit> =
        post(identity, "/v1/tasks/$taskId/complete", "{}").map { }

    suspend fun settleTask(
        identity: IdentityData,
        taskId: String,
        claimantId: String,
        settlementId: String,
        settlementMilli: Long,
        settlementMinutes: Int
    ): Result<Unit> =
        post(
            identity,
            "/v1/tasks/$taskId/settle",
            JsonCodec.json.encodeToString(SettleTaskBody(claimantId, settlementId, settlementMilli, settlementMinutes))
        ).map { }

    suspend fun cancelTask(identity: IdentityData, taskId: String): Result<Unit> =
        post(identity, "/v1/tasks/$taskId/cancel", "{}").map { }

    suspend fun putBackup(identity: IdentityData, blob: String): Result<Unit> =
        put(identity, "/v1/backup/${identity.userId}", JsonCodec.json.encodeToString(BlobBody(blob))).map { }

    suspend fun getBackup(userId: String, team: String? = null): Result<String> =
        getRaw("/v1/backup/" + android.net.Uri.encode(userId) +
            (team?.let { "?team=" + android.net.Uri.encode(it) } ?: "")).mapCatching {
            JsonCodec.json.decodeFromString<BlobBody>(it).blob
        }

    suspend fun putInvite(identity: IdentityData, code: String, inviteJson: String): Result<Unit> =
        put(identity, "/v1/join/$code", JsonCodec.json.encodeToString(InviteBody(inviteJson))).map { }

    suspend fun getInvite(code: String): Result<String> =
        getRaw("/v1/join/$code").mapCatching {
            JsonCodec.json.decodeFromString<InviteBody>(it).invite
        }

    suspend fun getProfile(userId: String): Result<ProfileRecord> =
        getRaw("/v1/profile/$userId").mapCatching {
            JsonCodec.json.decodeFromString<ProfileRecord>(it)
        }

    fun wsRequest(identity: IdentityData): Request {
        val path = "/v1/ws"
        val headers = CryptoBox.authHeaders(identity.mailboxToken, "GET", path, "")
        return Request.Builder()
            .url(url(identity, path))
            .header("ngrok-skip-browser-warning", "1")
            .addHeader("X-GF-User", identity.userId)
            .addHeader("X-GF-Team", identity.teamId)
            .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
            .build()
    }

    private suspend fun post(identity: IdentityData, path: String, body: String, auth: Boolean = true): Result<String> =
        request("POST", identity, path, body, auth)

    private suspend fun put(identity: IdentityData, path: String, body: String): Result<String> =
        request("PUT", identity, path, body, true)

    private suspend fun get(identity: IdentityData, path: String): Result<String> =
        request("GET", identity, path, "", true)

    private suspend fun getRaw(path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(BuildConfig.RELAY_URL.trimEnd('/') + path).get().build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) error("HTTP ${response.code}: ${text.take(180)}")
                text
            }
        }
    }

    private suspend fun request(
        method: String,
        identity: IdentityData?,
        path: String,
        body: String,
        auth: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(url(identity, path))
            if (auth && identity != null) {
                builder.addHeader("X-GF-User", identity.userId)
                builder.addHeader("X-GF-Team", identity.teamId)
                CryptoBox.authHeaders(identity.mailboxToken, method, path, body)
                    .forEach { (k, v) -> builder.addHeader(k, v) }
            }
            val requestBody = if (method == "GET") null else body.toRequestBody(jsonType)
            val request = when (method) {
                "GET" -> builder.get().build()
                "POST" -> builder.post(requestBody!!).build()
                else -> builder.put(requestBody!!).build()
            }
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) error("HTTP ${response.code}: ${text.take(180)}")
                if (text.isBlank()) text else {
                    runCatching { JsonCodec.json.decodeFromString<StringResult>(text) }
                        .getOrNull()
                        ?.let { if (!it.ok) error(it.error) }
                    text
                }
            }
        }
    }
}
