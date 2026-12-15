package com.gongfen.wallet

import com.gongfen.wallet.data.BackupBundle
import com.gongfen.wallet.data.CatalogPayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.TeamMemberEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份/恢复的端到端往返。
 *
 * 个人备份保留身份中的社区名和积分名；共享设置通过目录单独同步。
 */
class BackupRoundTripTest {

    private fun identity(
        teamName: String = "山居工会",
        pointsName: String = "工分"
    ) = IdentityData(
        userId = "GF-abc12345",
        teamId = "team-1",
        role = "ADMIN",
        name = "骆戡",
        teamName = teamName,
        pointsName = pointsName,
        encPriv = "priv",
        encPub = "pub",
        sigPriv = "spriv",
        sigPub = "spub",
        mailboxToken = "token",
        teamKey = "key",
        adminId = "GF-abc12345",
        adminEncPub = "pub",
        adminSigPub = "spub",
        recoveryCode = "AAAA-BBBB-CCCC-DDDD-EEEE-FFFF"
    )

    @Test
    fun `bundle 保留身份中的社区信息`() {
        val bundle = BackupBundle(
            identity = identity(teamName = "山居工会", pointsName = "贡献点")
        )
        val json = JsonCodec.json.encodeToString(BackupBundle.serializer(), bundle)
        val back = JsonCodec.json.decodeFromString<BackupBundle>(json)
        assertEquals("山居工会", back.identity.teamName)
        assertEquals("贡献点", back.identity.pointsName)
    }

    @Test
    fun `老备份没有团队字段也能解析`() {
        val legacy = """
            {"identity":{"userId":"GF-old","teamId":"t","role":"ADMIN","name":"老",
             "teamName":"旧社区","encPriv":"a","encPub":"b","sigPriv":"c","sigPub":"d",
             "mailboxToken":"e","teamKey":"f","adminId":"GF-old","adminEncPub":"b",
             "adminSigPub":"d","recoveryCode":"AAAA-BBBB-CCCC-DDDD-EEEE-FFFF"},
             "jobs":[],"members":[],"ledgerOps":[],"sessions":[],"tasks":[],"taskClaims":[]}
        """.trimIndent()
        val back = JsonCodec.json.decodeFromString<BackupBundle>(legacy)
        assertEquals("旧社区", back.identity.teamName)
        assertEquals("", back.identity.pointsName)
    }

    @Test
    fun `共享目录保留社区设置和封面`() {
        val catalog = CatalogPayload(
            teamName = "旧社区",
            pointsName = "贡献点",
            coverImage = "data:image/jpeg;base64,xxxx",
            version = 1
        )
        val back = JsonCodec.json.decodeFromString<CatalogPayload>(
            JsonCodec.json.encodeToString(CatalogPayload.serializer(), catalog)
        )
        assertEquals("旧社区", back.teamName)
        assertEquals("贡献点", back.pointsName)
        assertEquals("data:image/jpeg;base64,xxxx", back.coverImage)
    }

    @Test
    fun `成员表能完整往返`() {
        val m = TeamMemberEntity(
            userId = "GF-u1", name = "张三", bio = "种菜",
            encPub = "p", sigPub = "s", isAdmin = false,
            joinYear = 2023, joinMonth = 5, founder = true
        )
        val bundle = BackupBundle(identity = identity(), members = listOf(m))
        val back = JsonCodec.json.decodeFromString<BackupBundle>(
            JsonCodec.json.encodeToString(BackupBundle.serializer(), bundle)
        )
        val got = back.members.single()
        assertEquals("张三", got.name)
        assertEquals(2023, got.joinYear)
        assertEquals(5, got.joinMonth)
        assertTrue("开荒元老标志必须保留", got.founder)
    }
}
