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
