package com.gongfen.wallet

import com.gongfen.wallet.data.TaskRules
import com.gongfen.wallet.data.TaskStatus
import com.gongfen.wallet.data.PointsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务结算的零和额度校验。
 *
 * 修的是之前那个洞：发布者额度只够一个人，却能按“每人上限”把每个人都结算一遍，
 * 余额被干到 -信用额度 以下，整个账本的透支下限形同虚设。
 */
class TaskSettleCreditTest {

    private val reward = 1_000_000L   // 每人 1000
    private val durationMinutes = 60

    private fun share(actualMinutes: Int, amount: Long, allMinutes: Int, allAmounts: Long) =
        TaskRules.shareOf(actualMinutes, amount, allMinutes, allAmounts)

    @Test
    fun `单人任务份额就是原值`() {
        val (m, a, last) = share(60, reward, 60, reward)
        assertEquals(60, m)
        assertEquals(reward, a)
        assertTrue(last)
    }

    @Test
    fun `两个人同时完成 份额加起来不超过总额`() {
        val minutesSum = 60 + 45
        val amountsSum = reward + 600_000L
        val first = share(60, reward, minutesSum, amountsSum)
        val second = share(45, 600_000L, minutesSum, amountsSum)
        assertTrue("两份金额之和不能超总额", first.second + second.second <= amountsSum)
        assertTrue("两份时长之和不能超总时长", first.first + second.first <= minutesSum)
        assertFalse(first.third)
        assertFalse(second.third)
    }

    @Test
    fun `最后一个待结算的人必须能把剩余预算结清`() {
        // Posted payments are included in balance. Only pending payments are reserved.
        val balance = 1_000_000L
        val credit = 0L
        // No previous reservation for the first payment.
        val firstShort = TaskRules.settleShortfall(
            balance = balance,
            creditLimit = credit,
            alreadySpentMilli = 0,
            alreadyReservedMilli = 0L,
            minutesShare = 30,
            amountShare = 500_000L,
            lastClaimant = false
        )
        assertEquals(0, firstShort)
        // After 500 posted and another 500 reserved, no available balance remains.
        val secondShort = TaskRules.settleShortfall(
            balance = balance - 500_000L,
            creditLimit = credit,
            alreadySpentMilli = 500_000L,
            alreadyReservedMilli = 500_000L,
            minutesShare = 30,
            amountShare = 500_000L,
            lastClaimant = true
        )
        assertTrue("最后一个领取者付不起剩余预算时必须报缺 $secondShort", secondShort > 0)
        assertEquals(500_000L, secondShort)
    }

    @Test
    fun `额度足够时谁都不会被拦`() {
        val short = TaskRules.settleShortfall(
            balance = 5_000_000L,
            creditLimit = 2_000_000L,
            alreadySpentMilli = 0,
            alreadyReservedMilli = 2_000_000L,
            minutesShare = 30,
            amountShare = 1_000_000L,
            lastClaimant = true
        )
        assertEquals(0, short)
    }

    @Test
    fun `已花掉的钱会挤占剩余额度`() {
        val short = TaskRules.settleShortfall(
            balance = -100_000L, // 100 before spending 200
            creditLimit = 0L,
            alreadySpentMilli = 200_000L,
            alreadyReservedMilli = 0L,
            minutesShare = 60,
            amountShare = 100_000L,
            lastClaimant = true
        )
        assertEquals(200_000L, short)
    }

    @Test
    fun postedPaymentsAreNotSubtractedTwice() {
        assertEquals(0L, TaskRules.settleShortfall(
            balance = 500_000L, creditLimit = 0L,
            alreadySpentMilli = 500_000L, alreadyReservedMilli = 0L,
            minutesShare = 30, amountShare = 500_000L, lastClaimant = true
        ))
    }

    @Test
    fun `份额拆分不会产生负数或超过上限`() {
        for (minutes in listOf(1, 17, 60, 1440)) {
            for (amount in listOf(1L, 999L, reward, reward - 1)) {
                val (m, a, _) = share(minutes, amount, minutes * 3, amount * 3)
                assertTrue("minutes=$minutes amount=$amount 份额不能为负", m >= 1 && a >= 0)
                assertTrue(m <= minutes)
                assertTrue(a <= amount)
            }
        }
    }

    @Test
    fun `状态常量没被改坏`() {
        assertEquals("OPEN", TaskStatus.OPEN)
        assertEquals("FULL", TaskStatus.FULL)
        assertEquals("COMPLETED", TaskStatus.COMPLETED)
        assertEquals("CANCELLED", TaskStatus.CANCELLED)
    }

    @Test
    fun `加入码统一 8 位`() {
        assertEquals(8, PointsRules.CODE_LENGTH)
        assertEquals(8, PointsRules.randomCode().length)
        assertTrue(PointsRules.validCode("ABCD2345"))
        assertFalse(PointsRules.validCode("AB"))
    }
}
