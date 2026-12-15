package com.gongfen.wallet.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WalletMigrationTest {
    @Test fun migrateVersion4() = verifyUpgrade(4)
    @Test fun migrateVersion5() = verifyUpgrade(5)
    @Test fun migrateVersion6WithoutLegacyIndex() = verifyUpgrade(6)
    @Test fun migrateVersion6WithLegacyIndex() = verifyUpgrade(6, legacyIndex = true)

    private fun verifyUpgrade(version: Int, legacyIndex: Boolean = false) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${UUID.randomUUID()}.db"
        val op = LedgerOpEntity(
            id = "saved-op", kind = "TRANSFER", title = "保留账本", note = "升级前数据",
            totalMilli = 1234, participantsJson = "[]", jobName = "工种", sessionId = "session",
            occurredAt = 123456, createdBy = "member", status = "SYNCED", envelopeId = "envelope"
        )
        try {
            // Build the historical shape from unchanged tables, then remove newer objects.
            val seed = WalletDatabase.create(context, name)
            try {
                seed.ledgerOpDao().insert(op)
            } finally {
                seed.close()
            }
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("DROP INDEX IF EXISTS index_task_claims_taskId")
                if (version == 4) {
                    db.execSQL("DROP TABLE task_claims")
                    db.execSQL("DROP TABLE tasks")
                } else {
                    db.execSQL("INSERT INTO task_claims VALUES ('task','member','名字',1,2,3,'settlement',1234,60)")
                }
                if (legacyIndex) db.execSQL("CREATE INDEX index_ledger_ops_kind ON ledger_ops(kind)")
                db.version = version
            }

            // Open through the production builder: Room validates every table and index.
            val upgraded = WalletDatabase.create(context, name)
            try {
                assertEquals(op, upgraded.ledgerOpDao().byId(op.id))
                val db = upgraded.openHelper.writableDatabase
                assertEquals(7, db.version)
                db.query("PRAGMA index_list(ledger_ops)").use { cursor ->
                    val indices = mutableSetOf<String>()
                    while (cursor.moveToNext()) indices += cursor.getString(cursor.getColumnIndexOrThrow("name"))
                    assertEquals(
                        setOf("sqlite_autoindex_ledger_ops_1", "index_ledger_ops_occurredAt", "index_ledger_ops_sessionId"),
                        indices
                    )
                }
                if (version >= 5) {
                    assertEquals(
                        TaskClaimEntity("task", "member", "名字", 1, 2, 3, "settlement", 1234, 60),
                        upgraded.taskClaimDao().byId("task", "member")
                    )
                }
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
