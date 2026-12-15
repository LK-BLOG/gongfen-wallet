package com.gongfen.wallet

import com.gongfen.wallet.data.PointsRules
import com.gongfen.wallet.data.TaskRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRulesTest {
    @Test
    fun budgetIsPerPerson() {
        assertEquals(900_000L, TaskRules.totalBudget(300_000, 3))
        assertEquals(0L, TaskRules.totalBudget(300_000, 0))
    }

    @Test
    fun settlementProratesAndCaps() {
        assertEquals(300_000L, TaskRules.defaultSettlement(300_000, 60, 60))
        assertEquals(150_000L, TaskRules.defaultSettlement(300_000, 60, 30))
        assertEquals(300_000L, TaskRules.defaultSettlement(300_000, 60, 120))
        assertEquals(0L, TaskRules.defaultSettlement(300_000, 60, 0))
    }

    @Test
    fun pointsCodeRules() {
        assertTrue(PointsRules.validCode("GF2026"))
        assertTrue(PointsRules.validCode("abcd"))
        assertEquals("ABCD", PointsRules.normalizeCode(" abcd "))
        assertFalse(PointsRules.validCode("A1"))
        assertFalse(PointsRules.validCode("ABCDEFGHI"))
        assertTrue(PointsRules.validName("公分"))
        assertFalse(PointsRules.validName(""))
    }
}
