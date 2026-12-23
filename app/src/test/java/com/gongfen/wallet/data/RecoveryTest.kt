package com.gongfen.wallet.data

import android.app.Application
import androidx.room.Room
import com.gongfen.wallet.crypto.CryptoBox
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, manifest = Config.NONE)
class RecoveryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val file = UUID.randomUUID().toString()
    private fun open() = Room.databaseBuilder(context, WalletDatabase::class.java, file)
        .allowMainThreadQueries().build()
    private fun identity(url: String = ""): IdentityData {
        val pair = CryptoBox.newKeyPair()
        val pub = CryptoBox.encodePublic(pair.public)
        val priv = CryptoBox.encodePrivate(pair.private)
        return IdentityData("sender", file, "WORKER", "sender", "team", priv, pub, priv, pub,
            CryptoBox.b64(CryptoBox.randomBytes(32)), "", "admin", "", "", "", relayUrl = url, founder = true)
    }

    @Test fun scanSurvivesReplayAndMissingRows() = runBlocking {
        val db = open()
        try {
            val prefs = TeamPrefs(context, file)
            val repo = WalletRepository(context, db, prefs)
            val me = identity()
            prefs.cloudVersion = 7
            repo.saveMember(TeamMemberEntity("scan", "new"))
            val stale = MemberSnapshot("scan", "old", encPub = "", sigPub = "", isAdmin = false,
                joinYear = 0, joinMonth = 0, founder = false)
            for (version in listOf(6L, 7L)) {
                assertFalse(repo.mergeDirectory(me, CatalogPayload(version, members = listOf(stale)), true))
                assertFalse(repo.mergeDirectory(me, CatalogPayload(version, removedMemberIds = setOf("scan")), true))
            }
            assertTrue(repo.mergeDirectory(me, CatalogPayload(8), true))
            val removal = CatalogPayload(9, removedMemberIds = setOf("scan"))
            repo.mergeDirectory(me, removal, false)
            assertEquals("new", repo.member("scan")?.name)
            repo.mergeDirectory(me, removal, true)
            assertNull(repo.member("scan"))
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }

    @Test fun transferRollbackAndRestart() = runBlocking {
        val server = MockWebServer()
        server.start()
        var db = open()
        try {
            val me = identity(server.url("/").toString())
            val peer = TeamMemberEntity("peer", "peer", encPub = CryptoBox.encodePublic(CryptoBox.newKeyPair().public))
            fun repo() = WalletRepository(context, db, TeamPrefs(context, file))
            val sender = repo()
            sender.selfMember(me)
            sender.saveMember(peer)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER interrupt BEFORE INSERT ON ledger_ops BEGIN SELECT RAISE(ABORT, 'interrupted'); END"
            )
            val failed = sender.createTransfer(me, peer, 100, "")
            assertTrue(failed.exceptionOrNull().toString(), failed.exceptionOrNull().toString().contains("interrupted"))
            db.close()
            db = open()
            assertTrue(db.ledgerOpDao().allAsc().isEmpty())
            assertTrue(db.outboxDao().forBackup().isEmpty())
            val payment = repo().createTransfer(me, peer, 100, "").getOrThrow()
            db.close()
            db = open()
            val resumed = repo()
            assertEquals(payment.envelopeId, resumed.outboxDue().single().id)
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            assertEquals(true, resumed.deliver(me, payment.envelopeId))
            assertNull(resumed.deliver(me, payment.envelopeId))
            assertEquals(1, server.requestCount)
            assertEquals("DELIVERED", resumed.allOps().single().status)
            resumed.updateDelivery(payment.envelopeId, peer.userId)
            assertEquals("CONFIRMED", resumed.allOps().single().status)
            assertEquals(-100L, resumed.balanceOf(me.userId))
        } finally {
            db.close()
            server.shutdown()
            context.deleteDatabase(file)
        }
    }
}
