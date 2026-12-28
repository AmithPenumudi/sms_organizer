package app.smsorganizer.core.database

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-DB-02 on **UNENCRYPTED** Room (docs/07 §3.10): a database written at
 * version 1 by `MigrationTestHelper` from the committed `schemas/1.json`, then
 * opened by the **production builder**, which is what registers
 * [ALL_MIGRATIONS]. Going through [buildAppDatabase] and not
 * `runMigrationsAndValidate(..., *ALL_MIGRATIONS)` is the point: a builder that
 * forgot to add the migrations would pass the second and fail this.
 *
 * Whether a migration also works under SQLCipher's SQLite is not shown here;
 * it runs the same SQL, but only a device says so (docs/07 §7.2).
 */
@RunWith(RobolectricTestRunner::class)
class MigrationUnencryptedTest {
    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AppDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory(),
        )

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `a version 1 database opens through the builder, all the way to the current version, with its rows`() =
        runBlocking<Unit> {
            helper.createDatabase(NAME, 1).apply {
                execSQL(
                    "INSERT INTO message_label VALUES " +
                        "('SMS', 7, 3, 'BRAND', 'HDFCBK', 'TRANSACTIONAL', 'DLT_SUFFIX', 0.9, '1234', 1, 55)",
                )
                execSQL("INSERT INTO sender_profile VALUES ('BRAND', 'HDFCBK', 'PROMOTIONAL', 1, 0, 9)")
                close()
            }

            val database = buildAppDatabase(context, NAME, openHelperFactory = null)
            try {
                // The old rows are there.
                assertThat(database.senderProfiles().overrideCategory("BRAND", "HDFCBK")).isEqualTo("PROMOTIONAL")
                assertThat(database.senderProfiles().isBlocked("BRAND", "HDFCBK")).isTrue()
                database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM message_label").use {
                    it.moveToFirst()
                    assertThat(it.getInt(0)).isEqualTo(1)
                }
                // The new tables exist and are usable.
                assertThat(database.scanState().state()).isNull()
                database.messageLabels().upsert(
                    MessageLabelEntity("SMS", 8, 4, "BRAND", "X", "PERSONAL", "DEFAULT", 1f, null, 2, 1),
                    messageDate = 10,
                )
                database.openHelper.readableDatabase
                    .query(
                        "SELECT category FROM conversation_meta WHERE thread_id = 4",
                    ).use {
                        it.moveToFirst()
                        assertThat(it.getString(0)).isEqualTo("PERSONAL")
                    }
            } finally {
                database.close()
            }
        }

    /**
     * Step 2.6's migration, from a **version 2** database as `MigrationTestHelper` makes it from
     * `schemas/2.json`, through the production builder: the old rows are still there and the new table exists and
     * is usable.
     */
    @Test
    fun `a version 2 database opens through the builder at version 3 with its rows and a scheduled table`() =
        runBlocking<Unit> {
            helper.createDatabase(NAME_V2, 2).apply {
                execSQL("INSERT INTO sender_profile VALUES ('BRAND', 'HDFCBK', 'PROMOTIONAL', 1, 0, 9)")
                execSQL("INSERT INTO conversation_meta (thread_id, pinned, pinned_at) VALUES (7, 1, 5)")
                close()
            }

            val database = buildAppDatabase(context, NAME_V2, openHelperFactory = null)
            try {
                assertThat(database.senderProfiles().isBlocked("BRAND", "HDFCBK")).isTrue()
                assertThat(database.conversationMeta().pinnedAmong(listOf(7))).containsExactly(7L)

                val id =
                    database.scheduledMessages().insert(
                        ScheduledMessageEntity(
                            address = "+919876500000",
                            body = "hello",
                            subId = 1,
                            fireAt = 5,
                            state = "PENDING",
                            createdAt = 1,
                        ),
                    )
                assertThat(database.scheduledMessages().find(id)?.body).isEqualTo("hello")
                assertThat(database.scheduledMessages().find(id)?.claimedAt).isNull()
            } finally {
                database.close()
            }
        }

    /**
     * Step 2.23 (ADR-0052): `conversation_meta.hidden` goes, and SQLite on API 26 cannot drop a column, so the table is
     * rebuilt. **The table holds the user's pins, archive and mutes**: every other column of a full row must come
     * through, and an all-default row too.
     */
    @Test
    fun `a version 3 database loses the hidden column and nothing else from conversation_meta`() =
        runBlocking<Unit> {
            helper.createDatabase(NAME_V3, 3).apply {
                execSQL(
                    "INSERT INTO conversation_meta (thread_id, category, category_at, pinned, pinned_at, archived, " +
                        "archived_at, muted, hidden, last_sub_id) VALUES (7, 'PERSONAL', 11, 1, 12, 1, 13, 1, 1, 2)",
                )
                execSQL("INSERT INTO conversation_meta (thread_id) VALUES (8)")
                close()
            }

            val database = buildAppDatabase(context, NAME_V3, openHelperFactory = null)
            try {
                database.openHelper.readableDatabase.query("SELECT * FROM conversation_meta ORDER BY thread_id").use {
                    assertThat(it.columnNames.toList()).containsExactly(
                        "thread_id",
                        "category",
                        "category_at",
                        "pinned",
                        "pinned_at",
                        "archived",
                        "archived_at",
                        "muted",
                        "last_sub_id",
                    )
                    assertThat(it.count).isEqualTo(2)
                    it.moveToFirst()
                    val full =
                        listOf(
                            "thread_id",
                            "category",
                            "category_at",
                            "pinned",
                            "pinned_at",
                            "archived",
                            "archived_at",
                            "muted",
                            "last_sub_id",
                        ).map { column -> it.getString(it.getColumnIndexOrThrow(column)) }
                    assertThat(full).containsExactly("7", "PERSONAL", "11", "1", "12", "1", "13", "1", "2").inOrder()
                    it.moveToNext()
                    assertThat(it.getInt(it.getColumnIndexOrThrow("pinned"))).isEqualTo(0)
                    assertThat(it.getInt(it.getColumnIndexOrThrow("muted"))).isEqualTo(0)
                    assertThat(it.isNull(it.getColumnIndexOrThrow("category"))).isTrue()
                }
            } finally {
                database.close()
            }
        }

    private companion object {
        const val NAME_V3 = "migration-test-v3.db"
        const val NAME = "migration-test.db"
        const val NAME_V2 = "migration-test-v2.db"
    }
}
