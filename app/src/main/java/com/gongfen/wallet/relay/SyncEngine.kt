package com.gongfen.wallet.relay

import androidx.room.withTransaction
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.gongfen.wallet.WalletApp
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.crypto.EnvelopeKinds
import com.gongfen.wallet.data.Envelope
import com.gongfen.wallet.data.EnvelopePayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.TeamMemberEntity
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class SyncEngine(context: android.content.Context) {
    private val container = (context.applicationContext as WalletApp).container
    private val repo = container.repository
    private val relay = repo.relay

    data class SyncResult(val sent: Int, val received: Int, val applied: Int, val error: String? = null, val configurationError: Boolean = false)

    suspend fun sync(mailOnly: Boolean = false): SyncResult {
        val identity = repo.identityStore.load() ?: return SyncResult(0, 0, 0)
        val endpoint = relay.baseUrl(identity).toHttpUrlOrNull()
        if (endpoint == null || endpoint.host.endsWith(".invalid")) {
            return SyncResult(0, 0, 0, "请配置有效的中转地址", configurationError = true)
        }
        var sent = 0
        var received = 0
        var applied = 0
        if (!mailOnly) runCatching {
            relay.register(identity, CryptoBox.recoveryHash(identity.recoveryCode)).getOrThrow()
        }.onFailure {
            return SyncResult(0, 0, 0, it.message ?: "无法连接中转")
        }

        // 工作目录允许所有成员发布，所以所有角色都下载最新目录。
        runCatching { repo.downloadCatalog(identity) }
        var retry = false

        val mails = runCatching { relay.fetchMail(identity).getOrThrow() }.getOrElse {
            if (!mailOnly) sent += flushOutbox(identity) { retry = true }
            return SyncResult(sent, 0, 0, it.message ?: "拉取失败")
        }
        received = mails.count { it.envelope.header.teamId == identity.teamId }
        val ackIds = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        for (mail in mails) {
            val envelope = mail.envelope
            if (envelope.header.teamId != identity.teamId) continue
            val header = envelope.header
            try {
                val changed = repo.db.withTransaction {
                    // 旧版 LEDGER 标记可能早于入账，升级后重投时需再核对一次。
                    val key = if (header.kind == EnvelopeKinds.LEDGER) "ledger-v2:" + header.id else header.id
                    if (repo.db.inboxDao().contains(key) > 0) return@withTransaction false
                    val payload = CryptoBox.open(identity, envelope) ?: throw InvalidMail()
                    if (!applyEnvelope(identity, envelope, payload)) throw InvalidMail()
                    repo.markInbox(key, header.kind)
                    true
                }
                ackIds += mail.messageId
                if (changed) {
                    applied++
                    if (identity.isAdmin && header.kind in listOf(EnvelopeKinds.JOB, EnvelopeKinds.JOIN, EnvelopeKinds.PROFILE)) {
                        repo.uploadCatalog(identity)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: InvalidMail) {
                rejected += mail.messageId
            } catch (e: kotlinx.serialization.SerializationException) {
                rejected += mail.messageId
            } catch (e: Exception) {
                retry = true
            }
        }
        if (relay.ack(identity, ackIds, rejected).isFailure) retry = true
        if (mailOnly) {
            sent += flushOutbox(identity, receiptsOnly = true) { retry = true }
            return SyncResult(sent, received, applied, if (retry) "部分消息待重试" else null)
        }
        container.taskRepository.resumeSettlements(identity)
        sent += flushOutbox(identity) { retry = true }
        runCatching { container.taskRepository.refresh(identity) }
        val backup = repo.backup(identity, automatic = true)
        if (!retry && backup.isFailure) return SyncResult(sent, received, applied, "消息已同步，备份失败：" +
            backup.exceptionOrNull()?.message?.take(60))
        return SyncResult(sent, received, applied, if (retry) "部分消息待重试" else null)
    }

    private suspend fun flushOutbox(identity: IdentityData, receiptsOnly: Boolean = false, onFailure: () -> Unit): Int {
        var sent = 0
        val groups = repo.outboxDue().filter { !receiptsOnly || it.kind == EnvelopeKinds.RECEIPT }.groupBy { it.toUserId }.values
        for (batch in groups.chunked(4)) {
            val results = coroutineScope {
                batch.map { items -> async { items.map { repo.deliver(identity, it.id) } } }.awaitAll()
            }.flatten()
            sent += results.count { it == true }
            if (results.any { it == false }) onFailure()
        }
        return sent
    }

    private class InvalidMail : Exception()

    private suspend fun applyEnvelope(identity: IdentityData, envelope: Envelope, payload: EnvelopePayload): Boolean {
        val senderProfile = payload.profile ?: return false
        when (envelope.header.kind) {
            EnvelopeKinds.LEDGER -> {
                if (!repo.applyIncomingOp(payload.opJson)) return false
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.RESET -> {
                repo.applyReset(payload.resetAt)
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.SNAPSHOT -> {
                repo.applySnapshot(payload.snapshotJson)
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.PROFILE -> {
                repo.updateMemberFromProfile(senderProfile)
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.JOB -> {
                if (payload.deletedJobId.isNotBlank()) {
                    repo.deleteJob(payload.deletedJobId)
                } else {
                    val job = runCatching { JsonCodec.json.decodeFromString<com.gongfen.wallet.data.JobEntity>(payload.jobJson) }.getOrNull()
                    repo.saveJob(job ?: return false)
                }
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.JOIN -> {
                if (!identity.isAdmin) return false
                repo.saveMember(
                    TeamMemberEntity(
                        userId = senderProfile.userId,
                        name = senderProfile.name,
                        bio = senderProfile.bio,
                        encPub = senderProfile.encPub,
                        sigPub = senderProfile.sigPub,
                        isAdmin = false,
                        joinYear = payload.joinYear,
                        joinMonth = payload.joinMonth
                    )
                )
                val snapshot = repo.snapshotJson()
                val snapPayload = EnvelopePayload(
                    snapshotJson = snapshot,
                    note = "工会账本快照",
                    issuedAt = System.currentTimeMillis(),
                    profile = CryptoBox.signedProfile(identity)
                )
                val snapEnvelope = repo.buildEnvelope(identity, senderProfile.userId, senderProfile.encPub, EnvelopeKinds.SNAPSHOT, snapPayload)
                repo.enqueue(snapEnvelope, senderProfile.userId, EnvelopeKinds.SNAPSHOT)
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.RECEIPT -> {
                repo.updateDelivery(payload.originalId, envelope.header.from)
                return true
            }
        }
        return false
    }

    private suspend fun sendReceipt(identity: IdentityData, envelope: Envelope, senderEncPub: String) {
        if (envelope.header.from.isBlank() || senderEncPub.isBlank()) return
        val payload = EnvelopePayload(
            originalId = envelope.header.id,
            note = "已收到",
            issuedAt = System.currentTimeMillis(),
            profile = CryptoBox.signedProfile(identity)
        )
        val receipt = repo.buildEnvelope(identity, envelope.header.from, senderEncPub, EnvelopeKinds.RECEIPT, payload)
        repo.enqueue(receipt, envelope.header.from, EnvelopeKinds.RECEIPT)
    }
}
