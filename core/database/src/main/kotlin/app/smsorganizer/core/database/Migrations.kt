package app.smsorganizer.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 1 to 2 (step 2.2): the first migration in the project.
 *
 * Adds the two tables 2.2 is the first to use -- `scan_state`, the scan's
 * checkpoint, and `conversation_meta`, whose cached category the tabs read. The
 * statements are the ones Room wrote into `schemas/2.json`; Room checks the
 * result against that schema when the database opens, so a column that drifts
 * from the entity fails the first open and not a later query.
 */
val MIGRATION_1_2: Migration =
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `scan_state` (`id` INTEGER NOT NULL, `last_sms_id` INTEGER NOT NULL, " +
                    "`last_mms_id` INTEGER NOT NULL, `classifier_version` INTEGER NOT NULL, `completed_at` INTEGER, " +
                    "PRIMARY KEY(`id`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `conversation_meta` (`thread_id` INTEGER NOT NULL, `category` TEXT, " +
                    "`category_at` INTEGER, `pinned` INTEGER NOT NULL DEFAULT 0, `pinned_at` INTEGER, " +
                    "`archived` INTEGER NOT NULL DEFAULT 0, `archived_at` INTEGER, " +
                    "`muted` INTEGER NOT NULL DEFAULT 0, `hidden` INTEGER NOT NULL DEFAULT 0, " +
                    "`last_sub_id` INTEGER, PRIMARY KEY(`thread_id`))",
            )
        }
    }

/**
 * Version 2 to 3 (step 2.6): `scheduled_message`, the pending sends of FR-M21 (ADR-0024). The statements are
 * the ones Room wrote into `schemas/3.json`. Nothing existing is touched: no scheduled message could
 * have existed before this step.
 */
val MIGRATION_2_3: Migration =
    object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `scheduled_message` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`address` TEXT NOT NULL, `body` TEXT NOT NULL, `sub_id` INTEGER NOT NULL, " +
                    "`fire_at` INTEGER NOT NULL, `state` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`claimed_at` INTEGER)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_scheduled_message_state_fire_at` " +
                    "ON `scheduled_message` (`state`, `fire_at`)",
            )
        }
    }

/**
 * Version 3 to 4 (step 2.23, ADR-0052): `conversation_meta.hidden` goes with FR-P2. SQLite on API 26 has no
 * `DROP COLUMN`, so the table is rebuilt: create the new one as Room wrote it into `schemas/4.json`, copy every
 * other column by name, drop the old, rename. **Nothing else in the row changes** -- pins, archive and mutes are
 * the user's own. Room runs a migration in one transaction, so a failure leaves version 3 as it was.
 */
val MIGRATION_3_4: Migration =
    object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `conversation_meta_new` (`thread_id` INTEGER NOT NULL, `category` TEXT, " +
                    "`category_at` INTEGER, `pinned` INTEGER NOT NULL DEFAULT 0, `pinned_at` INTEGER, " +
                    "`archived` INTEGER NOT NULL DEFAULT 0, `archived_at` INTEGER, " +
                    "`muted` INTEGER NOT NULL DEFAULT 0, `last_sub_id` INTEGER, PRIMARY KEY(`thread_id`))",
            )
            val columns =
                "`thread_id`, `category`, `category_at`, `pinned`, `pinned_at`, `archived`, `archived_at`, " +
                    "`muted`, `last_sub_id`"
            db.execSQL(
                "INSERT INTO `conversation_meta_new` ($columns) SELECT $columns FROM `conversation_meta`",
            )
            db.execSQL("DROP TABLE `conversation_meta`")
            db.execSQL("ALTER TABLE `conversation_meta_new` RENAME TO `conversation_meta`")
        }
    }
