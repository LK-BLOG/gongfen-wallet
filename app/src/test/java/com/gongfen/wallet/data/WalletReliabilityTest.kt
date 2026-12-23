package com.gongfen.wallet.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WalletReliabilityTest {
    @Test fun settlementUsesCurrentDebitAndNetBalance() {
        val (minutes, amount, last) = TaskRules.shareOf(60, 100000L, 60, 100000L)
        assertEquals(100000L, TaskRules.settleShortfall(0, 0, 0, 0, minutes, amount, last))
        assertEquals(0L, TaskRules.settleShortfall(100000, 0, 0, 0, minutes, amount, last))
        assertEquals(0L, TaskRules.settleShortfall(60000, 40000, 40000, 0, minutes, amount, false))
        assertEquals(5000L, TaskRules.settleShortfall(60000, 40000, 40000, 5000, minutes, amount, false))
    }

    @Test fun wagesCheckEachShareIncludingRemainder() {
        val shares = LedgerMath.split(101, 2)
        assertEquals(1L, LedgerMath.shortfall(50, -shares[0], 0))
        assertEquals(0L, LedgerMath.shortfall(0, -shares[1], 50))
    }

    @Test fun failedSubmissionDoesNotRefresh() = runTest {
        var refreshed = false
        val result = finishSettlement({ error("relay offline") }, { refreshed = true })
        assertTrue(result.isFailure)
        assertFalse(refreshed)
    }

    @Test fun failedRefreshDoesNotUndoCommit() = runTest {
        var committed = 0
        val result = finishSettlement({ committed++ }, { error("refresh offline") })
        assertTrue(result.isSuccess)
        assertEquals(1, committed)
    }
}
