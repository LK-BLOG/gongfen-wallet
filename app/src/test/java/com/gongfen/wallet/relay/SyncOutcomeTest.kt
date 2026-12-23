package com.gongfen.wallet.relay

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncOutcomeTest {
    @Test fun returnedErrorsWithoutExceptions() {
        fun outcome(message: String?, config: Boolean = false) =
            syncOutcome(SyncEngine.SyncResult(0, 0, 0, message, config))
        assertEquals(SyncOutcome.SUCCESS, outcome(null))
        assertEquals(SyncOutcome.RETRY, outcome("timeout"))
        assertEquals(SyncOutcome.RETRY, outcome("HTTP 503: offline"))
        assertEquals(SyncOutcome.FAILURE, outcome("HTTP 401: expired"))
        assertEquals(SyncOutcome.FAILURE, outcome("备份失败：HTTP 403: forbidden"))
        assertEquals(SyncOutcome.FAILURE, outcome("invalid URL", true))
    }
}
