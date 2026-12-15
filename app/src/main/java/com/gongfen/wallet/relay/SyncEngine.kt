package com.gongfen.wallet.relay

import com.gongfen.wallet.WalletApp
import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.crypto.EnvelopeKinds
import com.gongfen.wallet.data.Envelope
import com.gongfen.wallet.data.EnvelopePayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.TeamMemberEntity
import kotlinx.serialization.encodeToString

class SyncEngine(context: android.content.Context) {
    private val container = (context.applicationContext as WalletApp).container
    private val repo = container.repository
    private val relay = repo.relay

    data class SyncResult(val sent: Int, val received: Int, val applied: Int, val error: String? = null)

    suspend fun sync(): SyncResult {
        val identity = repo.identityStore.load() ?: return SyncResult(0, 0, 0)
        var sent = 0
        var received = 0
        var applied = 0
        runCatching {
            relay.register(identity, CryptoBox.recoveryHash(identity.recoveryCode)).getOrThrow()
        }.onFailure {
            return SyncResult(0, 0, 0, it.message ?: "无法连接中转")
        }

        // 工作目录允许所有成员发布，所以所有角色都下载最新目录。
        runCatching { repo.downloadCatalog(identity) }
        sent += flushOutbox(identity)

        val mails = runCatching { relay.fetchMail(identity).getOrThrow() }.getOrElse {
            return SyncResult(sent, 0, 0, it.message ?: "拉取失败")
        }
        received = mails.count { it.envelope.header.teamId == identity.teamId }
        val ackIds = mutableListOf<String>()
        for (mail in mails) {
            val envelope = mail.envelope
            if (envelope.header.teamId != identity.teamId) continue
            ackIds += mail.messageId
            val payload = CryptoBox.open(identity, envelope) ?: continue
            if (!repo.markInbox(envelope.header.id, envelope.header.kind)) continue
            val ok = runCatching { applyEnvelope(identity, envelope, payload) }.getOrDefault(false)
            if (ok) applied++
        }
        runCatching { relay.ack(identity, ackIds) }
        sent += flushOutbox(identity)
        runCatching { container.taskRepository.refresh(identity) }
        runCatching { repo.backup(identity) }
        return SyncResult(sent, received, applied)
    }

    private suspend fun flushOutbox(identity: IdentityData): Int {
        var sent = 0
        for (item in repo.outboxDue()) {
            val envelope = runCatching { JsonCodec.json.decodeFromString<Envelope>(item.envelopeJson) }.getOrNull()
            if (envelope == null) {
                repo.markOutboxSent(item.id)
                continue
            }
            if (relay.sendMail(identity, item.toUserId, envelope).isSuccess) {
                repo.markOutboxSent(item.id)
                sent++
            } else {
                repo.retryOutbox(item)
            }
        }
        return sent
    }

    private suspend fun applyEnvelope(identity: IdentityData, envelope: Envelope, payload: EnvelopePayload): Boolean {
        val senderProfile = payload.profile ?: return false
        when (envelope.header.kind) {
            EnvelopeKinds.LEDGER -> {
                repo.applyIncomingOp(payload.opJson)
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
                if (identity.isAdmin) repo.uploadCatalog(identity)
                sendReceipt(identity, envelope, senderProfile.encPub)
                return true
            }
            EnvelopeKinds.JOB -> {
                if (payload.deletedJobId.isNotBlank()) {
                    repo.deleteJob(payload.deletedJobId)
                } else {
                    val job = runCatching { JsonCodec.json.decodeFromString<com.gongfen.wallet.data.JobEntity>(payload.jobJson) }.getOrNull()
                    if (job != null) repo.saveJob(job)
                }
                if (identity.isAdmin) repo.uploadCatalog(identity)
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
                repo.uploadCatalog(identity)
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
                // 账本零和，收据只用于去重后的送达确认。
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
