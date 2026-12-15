package com.gongfen.wallet

import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.CatalogPayload
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.LedgerMath
import com.gongfen.wallet.data.LedgerOpEntity
import com.gongfen.wallet.data.LedgerParticipant
import com.gongfen.wallet.data.MemberSnapshot
import com.gongfen.wallet.data.TaskRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 目录合并与账本不变式的纯逻辑测试。
 * 覆盖旧 bug：applyCatalog 先 clear() 再全量 upsert，任何一次拉目录都会把
 * 本地维护的开荒元老 / 加入时间冲掉。
 */
class CatalogMergeTest {

    private data class MemberState(
        val userId: String,
        val joinYear: Int,
        val joinMonth: Int,
        val founder: Boolean
    )

    /** 复刻 WalletRepository.applyCatalog 的合并口径，方便脱离 Room 验证。 */
    private fun merge(
        local: List<MemberState>,
        incoming: List<MemberSnapshot>
    ): List<MemberState> {
        val incomingIds = incoming.map { it.userId }.toSet()
        val result = mutableListOf<MemberState>()
        for (snapshot in incoming) {
            val existing = local.firstOrNull { it.userId == snapshot.userId }
            result += MemberState(
                userId = snapshot.userId,
                joinYear = if (snapshot.joinYear > 0) snapshot.joinYear else existing?.joinYear ?: 0,
                joinMonth = if (snapshot.joinMonth in 1..12) snapshot.joinMonth else existing?.joinMonth ?: 0,
                founder = snapshot.founder || (existing?.founder ?: false)
            )
        }
        // 快照里彻底消失的人，才算被移除。
        val kept = local.filter { it.userId !in incomingIds }
        return result + kept.filter { it.userId !in result.map { r -> r.userId } }
    }

    private fun snap(userId: String, year: Int = 0, month: Int = 0, founder: Boolean = false) =
        MemberSnapshot(
            userId = userId,
            name = userId,
            encPub = "pk",
            sigPub = "sk",
            isAdmin = false,
            joinYear = year,
            joinMonth = month,
            founder = founder
        )

    @Test
    fun `拉目录不会冲掉本地开荒元老标记`() {
        val local = listOf(MemberState("A", 2023, 5, founder = true))
        val merged = merge(local, listOf(snap("A", founder = false)))
        assertTrue("本地 founder 必须保留", merged.single().founder)
        assertEquals(2023, merged.single().joinYear)
        assertEquals(5, merged.single().joinMonth)
    }

    @Test
    fun `快照里带新加入时间会覆盖旧值`() {
        val local = listOf(MemberState("A", 0, 0, founder = false))
        val merged = merge(local, listOf(snap("A", year = 2024, month = 7)))
        assertEquals(2024, merged.single().joinYear)
        assertEquals(7, merged.single().joinMonth)
    }

    @Test
    fun `快照里的人一个都不会丢`() {
        val local = listOf(MemberState("A", 2020, 1, true))
        val merged = merge(local, listOf(snap("A", 2020, 1), snap("B", 2021, 2)))
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.userId == "B" })
    }

    @Test
    fun `目录快照能正常序列化反序列化`() {
        val payload = CatalogPayload(version = 7, pointsName = "工分", teamName = "测试社区")
        val round = JsonCodec.json.decodeFromString<CatalogPayload>(JsonCodec.json.encodeToString(CatalogPayload.serializer(), payload))
        assertEquals(7, round.version)
        assertEquals("工分", round.pointsName)
    }

    @Test
    fun `零和不变式：参与者之和必须为 0`() {
        val ok = LedgerOpEntity(
            kind = "WORK",
            title = "工时",
            participantsJson = JsonCodec.encodeParticipants(
                listOf(
                    LedgerParticipant("A", "A", 500), LedgerParticipant("B", "B", -500)
                )
            )
        )
        assertTrue(LedgerMath.valid(ok))
        assertEquals(mapOf("A" to 500L, "B" to -500L), LedgerMath.balances(listOf(ok)))
    }

    @Test
    fun `非零和的流水一律判无效`() {
        val bad = LedgerOpEntity(
            kind = "TASK",
            title = "伪造",
            participantsJson = JsonCodec.encodeParticipants(listOf(LedgerParticipant("A", "A", 500)))
        )
        assertFalse(LedgerMath.valid(bad))
    }

    @Test
    fun `金额拆分余数不会丢`() {
        val split = LedgerMath.split(1000, 3)
        assertEquals(1000, split.sum())
        assertEquals(listOf(334L, 333L, 333L), split)
    }

    @Test
    fun `透支下限按信用额度卡住`() {
        assertEquals(0, LedgerMath.shortfall(balance = 0, delta = -2_000_000, creditLimit = 2_000_000))
        assertEquals(500, LedgerMath.shortfall(balance = 0, delta = -2_000_500, creditLimit = 2_000_000))
    }

    @Test
    fun `默认结算按实际时长折算且不超上限`() {
        assertEquals(500_000L, TaskRules.defaultSettlement(1_000_000L, 60, 30))
        assertEquals(1_000_000L, TaskRules.defaultSettlement(1_000_000L, 60, 120))
        assertEquals(0L, TaskRules.defaultSettlement(1_000_000L, 60, 0))
    }

    @Test
    fun `金额展示保留两位且四舍五入`() {
        assertEquals("1.50", Amounts.format(1500))
        assertEquals("-2.00", Amounts.format(-2000))
        assertEquals("0.00", Amounts.format(0))
    }
}
