package app.smsorganizer.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteOpenHelper

/** The database file under `databases/`. */
const val DATABASE_NAME = "app.db"

/**
 * Every migration from version 1 up to [AppDatabase.VERSION], in order. Empty
 * while the schema is at 1. A schema change adds the `Migration` here **and** a
 * `MigrationTest` row (docs/04 §5); `ALL_MIGRATIONS` being a chain with no gaps
 * is what `AppDatabaseBuilderTest` checks.
 */
val ALL_MIGRATIONS: Array<Migration> = emptyArray()

/**
 * The one place a Room database is built, in the app and in tests.
 *
 * It takes the open-helper factory instead of choosing one, so the app passes
 * SQLCipher's and a Robolectric test passes none (Robolectric cannot load
 * SQLCipher's native library, docs/07 §3.10) -- and both go through the same
 * code, with the same migrations. A test that built its own `Room.databaseBuilder`
 * would be testing a database the app never ships.
 *
 * @param name the file name under `databases/`, or null for an in-memory
 *   database.
 * @param openHelperFactory null for Android's own SQLite.
 */
@Suppress("SpreadOperator") // once per process, over an array that is empty at version 1
fun buildAppDatabase(
    context: Context,
    name: String?,
    openHelperFactory: SupportSQLiteOpenHelper.Factory?,
): AppDatabase {
    val appContext = context.applicationContext
    val builder =
        if (name == null) {
            Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
        } else {
            Room.databaseBuilder(appContext, AppDatabase::class.java, name)
        }
    return builder
        .apply { openHelperFactory?.let { openHelperFactory(it) } }
        .addMigrations(*ALL_MIGRATIONS)
        .build()
}
