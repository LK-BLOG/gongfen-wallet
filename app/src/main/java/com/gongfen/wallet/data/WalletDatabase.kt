package com.gongfen.wallet.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        JobEntity::class,
        WorkSessionEntity::class,
        TeamMemberEntity::class,
        LedgerOpEntity::class,
        OutboxEntity::class,
        InboxEntity::class,
        TaskEntity::class,
        TaskClaimEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class WalletDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao
    abstract fun sessionDao(): SessionDao
    abstract fun memberDao(): MemberDao
    abstract fun ledgerOpDao(): LedgerOpDao
    abstract fun outboxDao(): OutboxDao
    abstract fun inboxDao(): InboxDao
    abstract fun taskDao(): TaskDao
    abstract fun taskClaimDao(): TaskClaimDao

    companion object {
        /**
         * 0.0.x 旧库（v1）→ 零和账本库（v3）。
         * 保留身份对应的成员与工种；旧流水/工时语义相反且非零和，直接清空并归零。
         * 不丢账号，管理员启动后不会再因为 member 缺失报错。
         */
        private val MIGRATION_1_4 = object : Migration(1, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `jobs_new` (" +
                        "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `emoji` TEXT NOT NULL, " +
                        "`rateMilli` INTEGER NOT NULL, `rateMinutes` INTEGER NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `version` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO `jobs_new` (`id`,`name`,`emoji`,`rateMilli`,`rateMinutes`,`enabled`,`sortOrder`,`version`) " +
                        "SELECT `id`,`name`,`emoji`,`rateMilliPerHour`,60,`enabled`,`sortOrder`,`version` FROM `jobs`"
                )
                db.execSQL("DROP TABLE IF EXISTS `jobs`")
                db.execSQL("ALTER TABLE `jobs_new` RENAME TO `jobs`")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `members_new` (" +
                        "`userId` TEXT NOT NULL, `name` TEXT NOT NULL, `bio` TEXT NOT NULL, `color` TEXT NOT NULL, " +
                        "`encPub` TEXT NOT NULL, `sigPub` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, " +
                        "`joinYear` INTEGER NOT NULL, `joinMonth` INTEGER NOT NULL, `founder` INTEGER NOT NULL, " +
                        "`joinedAt` INTEGER NOT NULL, `lastSeen` INTEGER NOT NULL, PRIMARY KEY(`userId`))"
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO `members_new` (`userId`,`name`,`bio`,`color`,`encPub`,`sigPub`,`isAdmin`,`joinYear`,`joinMonth`,`founder`,`joinedAt`,`lastSeen`) " +
                        "SELECT `userId`,`name`,'',`color`,`encPub`,`sigPub`,`isAdmin`,0,0,0,`joinedAt`,`lastSeen` FROM `members`"
                )
                db.execSQL("DROP TABLE IF EXISTS `members`")
                db.execSQL("ALTER TABLE `members_new` RENAME TO `members`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_members_userId` ON `members` (`userId`)")

                // 旧工时语义相反，不迁移；新账本从 0 开始。
                db.execSQL("DROP TABLE IF EXISTS `sessions`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sessions` (" +
                        "`id` TEXT NOT NULL, `jobId` TEXT NOT NULL, `jobName` TEXT NOT NULL, `emoji` TEXT NOT NULL, " +
                        "`rateMilli` INTEGER NOT NULL, `rateMinutes` INTEGER NOT NULL, `payerIdsJson` TEXT NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `activeMs` INTEGER NOT NULL, " +
                        "`pointsMilli` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sessions_endedAt` ON `sessions` (`endedAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ledger_ops` (" +
                        "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `note` TEXT NOT NULL, " +
                        "`totalMilli` INTEGER NOT NULL, `participantsJson` TEXT NOT NULL, `jobName` TEXT NOT NULL, " +
                        "`sessionId` TEXT NOT NULL, `occurredAt` INTEGER NOT NULL, `createdBy` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, `envelopeId` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_ops_occurredAt` ON `ledger_ops` (`occurredAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_ops_sessionId` ON `ledger_ops` (`sessionId`)")

                // 旧中转协议消息直接丢弃，防止新 SyncEngine 收到旧 PAY/CC 等类型。
                db.execSQL("DROP TABLE IF EXISTS `outbox`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `outbox` (" +
                        "`id` TEXT NOT NULL, `toUserId` TEXT NOT NULL, `kind` TEXT NOT NULL, `envelopeJson` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `attempts` INTEGER NOT NULL, `nextAttemptAt` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_createdAt` ON `outbox` (`createdAt`)")
                db.execSQL("DROP TABLE IF EXISTS `inbox`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `inbox` (`envelopeId` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, `kind` TEXT NOT NULL, PRIMARY KEY(`envelopeId`))"
                )

                db.execSQL("DROP TABLE IF EXISTS `transactions`")
                db.execSQL("DROP TABLE IF EXISTS `team_ledger`")
                db.execSQL("DROP TABLE IF EXISTS `rewards`")
            }
        }

        /**
         * 中间版本 v3 的 DB 可能已带 bio（14:04 之后装过），也可能没有（14:04 之前装过）。
         * 所以这里先查 PRAGMA，避免重复加列导致管理员启动直接崩。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                var hasBio = false
                val cursor = db.query("PRAGMA table_info(`members`)")
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == "bio") {
                        hasBio = true
                        break
                    }
                }
                cursor.close()
                if (!hasBio) {
                    db.execSQL("ALTER TABLE `members` ADD COLUMN `bio` TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tasks` (" +
                        "`id` TEXT NOT NULL, `publisherId` TEXT NOT NULL, `publisherName` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `durationMinutes` INTEGER NOT NULL, `rewardMilli` INTEGER NOT NULL, " +
                        "`requiredPeople` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_status` ON `tasks` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_publisherId` ON `tasks` (`publisherId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_createdAt` ON `tasks` (`createdAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `task_claims` (" +
                        "`taskId` TEXT NOT NULL, `userId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`claimedAt` INTEGER NOT NULL, `completedAt` INTEGER NOT NULL, `settledAt` INTEGER NOT NULL, " +
                        "`settlementId` TEXT NOT NULL, `settlementMilli` INTEGER NOT NULL, `settlementMinutes` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`taskId`, `userId`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_claims_userId` ON `task_claims` (`userId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_claims_settledAt` ON `task_claims` (`settledAt`)")
                // v5 起结算/发布要按 taskId 拉同任务的所有领取者，补上这个索引（v5→v6 已覆盖的新库走这里）。
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_claims_taskId` ON `task_claims` (`taskId`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 只加索引，不改表结构，不动一行数据。
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_claims_taskId` ON `task_claims` (`taskId`)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 旧迁移曾创建实体未声明的索引；兼容有/无该索引的 v6 库，保留全部数据。
                db.execSQL("DROP INDEX IF EXISTS `index_ledger_ops_kind`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_claims_taskId` ON `task_claims` (`taskId`)")
            }
        }

        /**
         * 注意：这里**故意不挂** fallbackToDestructiveMigration()。
         * 以前挂着的后果是任何一次版本跳变都直接清库，用户只能靠恢复码救回来。
         * 现在未覆盖的版本升级会抛异常而不是静默删数据，逼着以后加版本的人写迁移。
         */
        fun create(context: Context, name: String = "gongfen_wallet.db"): WalletDatabase = Room.databaseBuilder(
            context.applicationContext,
            WalletDatabase::class.java,
            name
        )
            .addMigrations(MIGRATION_1_4, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
            .build()
    }
}
