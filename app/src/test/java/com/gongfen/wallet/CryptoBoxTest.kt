package com.gongfen.wallet

import com.gongfen.wallet.crypto.CryptoBox
import com.gongfen.wallet.data.Envelope
import com.gongfen.wallet.data.EnvelopePayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.InvitePayload
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.LedgerMath
import com.gongfen.wallet.data.LedgerOpEntity
import com.gongfen.wallet.data.LedgerParticipant
import com.gongfen.wallet.data.MemberTier
import com.gongfen.wallet.data.Membership
import com.gongfen.wallet.data.TeamMemberEntity
import com.gongfen.wallet.timer.TimeMath
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CryptoBoxTest {
    private fun identity(name: String, team: String = "山居工会"): IdentityData {
        val enc = CryptoBox.newKeyPair()
        val sig = CryptoBox.newKeyPair()
        val pub = CryptoBox.encodePublic(enc.public)
        return IdentityData(
            userId = "GF-" + CryptoBox.sha256(CryptoBox.unb64(pub)).take(8).joinToString("") { "%02x".format(it) },
            teamId = "team-1",
            role = "WORKER",
            name = name,
            teamName = team,
            encPriv = CryptoBox.encodePrivate(enc.private),
            encPub = pub,
            sigPriv = CryptoBox.encodePrivate(sig.private),
            sigPub = CryptoBox.encodePublic(sig.public),
            mailboxToken = CryptoBox.b64(CryptoBox.randomBytes(32)),
            teamKey = CryptoBox.b64(CryptoBox.randomBytes(32)),
            adminId = "GF-admin",
            adminEncPub = pub,
            adminSigPub = CryptoBox.encodePublic(sig.public),
            recoveryCode = CryptoBox.newRecoveryCode()
        )
    }

    @Test
    fun sealOpenRoundTrip() {
        val alice = identity("小A")
        val bob = identity("小B")
        val payload = EnvelopePayload(note = "洗碗", opJson = "{\"x\":1}", profile = CryptoBox.signedProfile(alice))
        val envelope = CryptoBox.seal(alice, bob.encPub, bob.userId, "LEDGER", JsonCodec.json.encodeToString(payload))
        val opened = CryptoBox.open(bob, envelope)
        assertNotNull(opened)
        assertEquals("洗碗", opened!!.note)
        assertEquals("{\"x\":1}", opened.opJson)
    }

    @Test
    fun tamperedCiphertextFails() {
        val alice = identity("小A")
        val bob = identity("小B")
        val payload = EnvelopePayload(note = "9", profile = CryptoBox.signedProfile(alice))
        val envelope = CryptoBox.seal(alice, bob.encPub, bob.userId, "LEDGER", JsonCodec.json.encodeToString(payload))
        val raw = CryptoBox.unb64(envelope.ciphertext)
        raw[0] = (raw[0].toInt() xor 1).toByte()
        assertNull(CryptoBox.open(bob, envelope.copy(ciphertext = CryptoBox.b64(raw))))
    }

    @Test
    fun wrongRecipientFails() {
        val alice = identity("小A")
        val bob = identity("小B")
        val eve = identity("小E")
        val payload = EnvelopePayload(note = "1", profile = CryptoBox.signedProfile(alice))
        val envelope: Envelope = CryptoBox.seal(alice, bob.encPub, bob.userId, "LEDGER", JsonCodec.json.encodeToString(payload))
        assertNull(CryptoBox.open(eve, envelope))
    }

    @Test
    fun spoofedSenderFails() {
        val alice = identity("小A")
        val bob = identity("小B")
        val eve = identity("小E")
        val payload = EnvelopePayload(note = "1", profile = CryptoBox.signedProfile(eve))
        val envelope = CryptoBox.seal(alice, bob.encPub, bob.userId, "LEDGER", JsonCodec.json.encodeToString(payload))
        assertNull(CryptoBox.open(bob, envelope))
    }

    @Test
    fun profileAndInviteVerify() {
        val admin = identity("管理员", "山居工会")
        val profile = CryptoBox.signedProfile(admin)
        assertTrue(CryptoBox.verifyProfile(profile))
        assertFalse(CryptoBox.verifyProfile(profile.copy(name = "黑客")))
        val invite = CryptoBox.signInvite(admin, "{\"jobs\":[]}", "https://x")
        assertTrue(CryptoBox.verifyInvite(invite))
        assertFalse(CryptoBox.verifyInvite(invite.copy(teamKey = "bad")))
    }

    @Test
    fun recoveryCodeRoundTrip() {
        val alice = identity("小A")
        val blob = CryptoBox.encryptWithRecoveryCode(alice.recoveryCode, alice.userId, "hello-gongfen")
        assertEquals("hello-gongfen", CryptoBox.decryptWithRecoveryCode(alice.recoveryCode, alice.userId, blob))
        assertNull(CryptoBox.decryptWithRecoveryCode(CryptoBox.newRecoveryCode(), alice.userId, blob))
    }

    @Test
    fun dataClassSerializationRoundTrip() {
        val alice = identity("小A")
        val invite = CryptoBox.signInvite(alice, "x", "url")
        val back = JsonCodec.json.decodeFromString<InvitePayload>(JsonCodec.json.encodeToString(invite))
        assertTrue(CryptoBox.verifyInvite(back))
    }
}

class TimerMathTest {
    @Test
    fun pointsUseConfigurableUnit() {
        // 每 10 分钟 30 公分 = 每小时 180 公分
        assertEquals(30_000L, TimeMath.pointsFor(600_000, 30_000, 10))
        assertEquals(15_000L, TimeMath.pointsFor(300_000, 30_000, 10))
        assertEquals(0L, TimeMath.pointsFor(0, 30_000, 10))
        assertEquals(0L, TimeMath.pointsFor(600_000, 0, 10))
        assertEquals(0L, TimeMath.pointsFor(600_000, 30_000, 0))
    }

    @Test
    fun pausedDoesNotGrow() {
        val base = 3_600_000L
        assertEquals(base, TimeMath.elapsed(base, true, true, 0, 9_999_999_999))
    }

    @Test
    fun runningGrowsAndCaps() {
        assertEquals(6_000L, TimeMath.elapsed(1_000, true, false, 100_000, 105_000))
        assertEquals(TimeMath.MAX_SESSION_MS, TimeMath.elapsed(0, true, false, 0, Long.MAX_VALUE / 4))
        assertEquals(0L, TimeMath.elapsed(0, true, false, 100_000, 50_000))
    }

    @Test
    fun durationFormat() {
        assertEquals("01:02:03", TimeMath.formatDuration(3_723_000))
        assertEquals("00:00", TimeMath.formatClock(0))
    }
}

class LedgerTest {
    private fun op(id: String, parts: List<LedgerParticipant>) = LedgerOpEntity(
        id = id,
        kind = "WORK",
        title = "工时",
        totalMilli = parts.filter { it.deltaMilli < 0 }.sumOf { -it.deltaMilli },
        participantsJson = JsonCodec.encodeParticipants(parts)
    )

    @Test
    fun zeroSumBalances() {
        val ops = listOf(
            op("a", listOf(
                LedgerParticipant("worker", "打工的", 30_000),
                LedgerParticipant("boss1", "老板一", -15_000),
                LedgerParticipant("boss2", "老板二", -15_000)
            )),
            op("b", listOf(
                LedgerParticipant("boss1", "老板一", -5_000),
                LedgerParticipant("worker", "打工的", 5_000)
            ))
        )
        val balances = LedgerMath.balances(ops)
        assertEquals(35_000L, balances["worker"])
        assertEquals(-20_000L, balances["boss1"])
        assertEquals(-15_000L, balances["boss2"])
        assertEquals(0L, balances.values.sum())
        assertTrue(ops.all { LedgerMath.valid(it) })
    }

    @Test
    fun splitIsExact() {
        val parts = LedgerMath.split(100, 3)
        assertEquals(listOf(34L, 33L, 33L), parts)
        assertEquals(100L, parts.sum())
    }

    @Test
    fun creditLimitShortfall() {
        assertEquals(0L, LedgerMath.shortfall(balance = 0, delta = -2_000_000, creditLimit = 2_000_000))
        assertEquals(1L, LedgerMath.shortfall(balance = 0, delta = -2_000_001, creditLimit = 2_000_000))
        assertEquals(5_000L, LedgerMath.shortfall(balance = 100_000, delta = -400_000, creditLimit = 295_000))
        assertEquals(1L, LedgerMath.shortfall(balance = 0, delta = -1, creditLimit = 0))
    }
}

class MembershipTest {
    private fun member(year: Int, month: Int = 0, founder: Boolean = false) =
        TeamMemberEntity(userId = "u", name = "n", joinYear = year, joinMonth = month, founder = founder)

    @Test
    fun tiersAndLimits() {
        val now = Calendar.getInstance()
        val thisYear = now.get(Calendar.YEAR)
        assertEquals(MemberTier.NEW, Membership.tier(member(thisYear, 1)))
        assertEquals(MemberTier.VIP, Membership.tier(member(thisYear - 2, 1)))
        assertEquals(MemberTier.FOUNDER, Membership.tier(member(thisYear, 1, founder = true)))
        assertEquals(0L, Membership.creditLimitMilli(MemberTier.NEW))
        assertEquals(2_000_000L, Membership.creditLimitMilli(MemberTier.VIP))
        assertEquals(10_000_000L, Membership.creditLimitMilli(MemberTier.FOUNDER))
    }
}
