package com.gongfen.wallet

import com.gongfen.wallet.data.BackupBundle
import com.gongfen.wallet.data.JsonCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCompatibilityTest {
    @Test
    fun oldBackupCanBeDecoded() {
        val legacy = """
            {
              "identity": {
                "userId":"GF-legacy","teamId":"t","role":"ADMIN","name":"老管理员",
                "teamName":"山居工会","encPriv":"x","encPub":"y","sigPriv":"z","sigPub":"w",
                "mailboxToken":"m","teamKey":"k","adminId":"GF-legacy","adminEncPub":"y",
                "adminSigPub":"w","recoveryCode":"AAAA-BBBB-CCCC-DDDD-EEEE-FFFF","relayUrl":""
              },
              "jobs":[
                {"id":"j1","name":"洗碗","emoji":"🍽️","rateMilliPerHour":30000,"enabled":true,"sortOrder":0}
              ],
              "rewards":[],
              "members":[
                {"userId":"GF-legacy","name":"老管理员","color":"#07C160","encPub":"y","sigPub":"w",
                 "isAdmin":true,"joinedAt":1,"lastSeen":1}
              ],
              "transactions":[],
              "sessions":[
                {"id":"s1","jobId":"j1","jobName":"洗碗","emoji":"🍽️","rateMilliPerHour":30000,
                 "startedAt":1,"endedAt":2,"activeMs":600000,"pointsMilli":30000,
                 "revokedAt":0,"status":"EARNED"}
              ],
              "ledger":[],
              "createdAt":1
            }
        """.trimIndent()
        val bundle = JsonCodec.json.decodeFromString<BackupBundle>(legacy)
        assertEquals(30_000L, bundle.jobs.single().rateMilli)
        assertEquals(60, bundle.jobs.single().rateMinutes)
        assertEquals(30_000L, bundle.sessions.single().rateMilli)
        assertEquals(60, bundle.sessions.single().rateMinutes)
        assertTrue(bundle.ledgerOps.isEmpty())
        assertEquals("老管理员", bundle.identity.name)
    }
}
