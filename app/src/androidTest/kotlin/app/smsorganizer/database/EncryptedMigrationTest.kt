package app.smsorganizer.database

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.MIGRATION_1_2
import app.smsorganizer.core.database.MIGRATION_2_3
import app.smsorganizer.core.database.MIGRATION_3_4
import app.smsorganizer.core.database.buildAppDatabase
import com.google.common.truth.Truth.assertThat
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TC-DB-02 **on the real SQLCipher**, which the JVM tests cannot load: the version 3 to 4 migration (step 2.23,
 * ADR-0052) rebuilds `conversation_meta`, the table holding the user's pins, archive and mutes. Two claims: every row
 * comes through with its values, and a migration that fails **after** dropping the old table leaves version 3 exactly
 * as it was. All rows are invented.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedMigrationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** SQLCipher keeps the array it is given, so every opener gets its own copy. */
    private fun key() = "a test passphrase".toByteArray()

    private fun factory() = SupportOpenHelperFactory(key())

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java, emptyList(), factory())

    @Before
    fun loadAndClean() {
        System.loadLibrary("sqlcipher")
        context.deleteDatabase(NAME)
    }

    @After
    fun clean() {
        context.deleteDatabase(NAME)
    }

    private fun seedVersion3() {
        helper.createDatabase(NAME, 3).apply {
            val columns =
                "thread_id, category, category_at, pinned, pinned_at, archived, archived_at, muted, hidden, last_sub_id"
            for (row in SEED) execSQL("INSERT INTO conversation_meta ($columns) VALUES ($row)")
            close()
        }
        // Not a vacuous pass on a plain file: an SQLite database that is not encrypted starts with this text.
        val header = context.getDatabasePath(NAME).inputStream().use { input -> ByteArray(15).also { input.read(it) } }
        assertThat(String(header)).isNotEqualTo("SQLite format 3")
    }

    private fun rows(query: (String) -> android.database.Cursor): List<List<String?>> =
        query("SELECT $KEPT FROM conversation_meta ORDER BY thread_id").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) })
            }
        }

    @Test
    fun everyRowSurvivesTheMigrationOnAnEncryptedDatabase() {
        seedVersion3()

        val database = buildAppDatabase(context, NAME, factory())
        try {
            val db = database.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(4)
            assertThat(rows { db.query(it) }).containsExactlyElementsIn(EXPECTED).inOrder()
            db
                .query(
                    "SELECT * FROM conversation_meta",
                ).use { assertThat(it.columnNames.toList()).doesNotContain("hidden") }
        } finally {
            database.close()
        }
    }

    @Test
    fun aMigrationThatFailsAfterDroppingTheTableLeavesVersion3Intact() {
        seedVersion3()
        val failsAtTheEnd =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    MIGRATION_3_4.migrate(db)
                    db.execSQL("COMMIT")
                    db.execSQL("BEGIN")
                    error("injected after the old table was dropped")
                }
            }

        val database =
            Room
                .databaseBuilder(context, AppDatabase::class.java, NAME)
                .openHelperFactory(factory())
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, failsAtTheEnd)
                .build()
        val failure = assertThrows(Exception::class.java) { database.openHelper.writableDatabase }
        assertThat(generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.joinToString())
            .contains("injected after the old table was dropped")
        database.close()

        val raw =
            SQLiteDatabase.openDatabase(
                context.getDatabasePath(NAME).path,
                key(),
                null,
                SQLiteDatabase.OPEN_READONLY,
                null,
            )
        try {
            assertThat(raw.version).isEqualTo(3)
            assertThat(rows { raw.rawQuery(it, null) }).containsExactlyElementsIn(EXPECTED).inOrder()
            raw.rawQuery("SELECT hidden FROM conversation_meta WHERE thread_id = 5", null).use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getInt(0)).isEqualTo(1)
            }
        } finally {
            raw.close()
        }
    }

    private companion object {
        const val NAME = "encrypted-migration-test.db"
        const val KEPT =
            "thread_id, category, category_at, pinned, pinned_at, archived, archived_at, muted, last_sub_id"

        /** pinned, archived, muted, all three, only the dropped flag, and nothing set. */
        val SEED =
            listOf(
                "1, 'PERSONAL', 11, 1, 101, 0, NULL, 0, 0, NULL",
                "2, 'TRANSACTIONAL', 12, 0, NULL, 1, 102, 0, 0, 1",
                "3, 'PROMOTIONAL', 13, 0, NULL, 0, NULL, 1, 0, 2",
                "4, 'PERSONAL', 14, 1, 104, 1, 105, 1, 0, 1",
                "5, NULL, NULL, 0, NULL, 0, NULL, 0, 1, NULL",
                "6, NULL, NULL, 0, NULL, 0, NULL, 0, 0, NULL",
            )

        val EXPECTED =
            listOf(
                listOf("1", "PERSONAL", "11", "1", "101", "0", null, "0", null),
                listOf("2", "TRANSACTIONAL", "12", "0", null, "1", "102", "0", "1"),
                listOf("3", "PROMOTIONAL", "13", "0", null, "0", null, "1", "2"),
                listOf("4", "PERSONAL", "14", "1", "104", "1", "105", "1", "1"),
                listOf("5", null, null, "0", null, "0", null, "0", null),
                listOf("6", null, null, "0", null, "0", null, "0", null),
            )
    }
}
