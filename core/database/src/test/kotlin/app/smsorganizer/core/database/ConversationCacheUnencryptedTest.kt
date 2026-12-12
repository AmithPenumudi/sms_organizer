package app.smsorganizer.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The conversation's cached category and the label write that keeps it
 * (docs/05 §7, ADR-0017), and `scan_state`, on **UNENCRYPTED** Room
 * (docs/07 §3.10).
 */
@RunWith(RobolectricTestRunner::class)
class ConversationCacheUnencryptedTest {
    private lateinit var database: AppDatabase

    @Before
    fun open() {
        database = buildAppDatabase(ApplicationProvider.getApplicationContext<Context>(), "cache-test.db", null)
    }

    @After
    fun close() = database.close()

    @Test
    fun `a labelled message sets the conversation's category and the date it came from`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100)

            assertThat(cache(5)).isEqualTo("TRANSACTIONAL" to 100L)
        }

    @Test
    fun `a newer message moves the category`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100)
            put(id = 2, thread = 5, category = "PROMOTIONAL", at = 200)

            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 200L)
        }

    /** The scan visits ids in order across two tables, so an old message can arrive last. */
    @Test
    fun `an older message arriving later does not move the category back`() =
        runBlocking<Unit> {
            put(id = 2, thread = 5, category = "PROMOTIONAL", at = 200)
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100)

            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 200L)
        }

    @Test
    fun `of two messages with one date the one written last decides`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100)
            put(id = 2, thread = 5, category = "PROMOTIONAL", at = 100)

            assertThat(cache(5)?.first).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `each thread has its own category`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100)
            put(id = 2, thread = 6, category = "PROMOTIONAL", at = 50)

            assertThat(cache(5)?.first).isEqualTo("TRANSACTIONAL")
            assertThat(cache(6)?.first).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `a verdict does not displace the user's, in the label or in the cache`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "PROMOTIONAL", at = 100, reason = "USER_OVERRIDE")

            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 300, reason = "DLT_SUFFIX")

            assertThat(labelOf(1)).isEqualTo("PROMOTIONAL" to "USER_OVERRIDE")
            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 100L)
        }

    /** ADR-0017: the skip is per message, so it never holds back a newer one in the thread. */
    @Test
    fun `a refused verdict leaves the thread free to follow its newer messages`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "PROMOTIONAL", at = 100, reason = "USER_OVERRIDE")
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100, reason = "DLT_SUFFIX")

            put(id = 2, thread = 5, category = "TRANSACTIONAL", at = 200, reason = "DLT_SUFFIX")

            assertThat(cache(5)).isEqualTo("TRANSACTIONAL" to 200L)
        }

    @Test
    fun `a refused write in a batch does not stop the writes after it`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "PROMOTIONAL", at = 100, reason = "USER_OVERRIDE")

            database.messageLabels().saveAll(
                listOf(
                    DatedLabelEntity(entity(1, 5, "TRANSACTIONAL", "DLT_SUFFIX"), messageDate = 100),
                    DatedLabelEntity(entity(2, 6, "PERSONAL", "DEFAULT"), messageDate = 50),
                ),
            )

            assertThat(labelOf(1)).isEqualTo("PROMOTIONAL" to "USER_OVERRIDE")
            assertThat(labelOf(2)).isEqualTo("PERSONAL" to "DEFAULT")
            assertThat(cache(6)?.first).isEqualTo("PERSONAL")
        }

    @Test
    fun `the user's own verdict does replace an earlier one`() =
        runBlocking<Unit> {
            put(id = 1, thread = 5, category = "TRANSACTIONAL", at = 100, reason = "DLT_SUFFIX")

            put(id = 1, thread = 5, category = "PROMOTIONAL", at = 100, reason = "USER_OVERRIDE")

            assertThat(labelOf(1)).isEqualTo("PROMOTIONAL" to "USER_OVERRIDE")
        }

    @Test
    fun `a batch is stored whole`() =
        runBlocking<Unit> {
            database.messageLabels().saveAll(
                (1L..3L).map { DatedLabelEntity(entity(it, 5, "PERSONAL", "DEFAULT"), messageDate = it) },
            )

            assertThat((1L..3L).map { labelOf(it) }).containsExactly(
                "PERSONAL" to "DEFAULT",
                "PERSONAL" to "DEFAULT",
                "PERSONAL" to "DEFAULT",
            )
        }

    @Test
    fun `no scan state until one is saved, then the one saved`() =
        runBlocking<Unit> {
            assertThat(database.scanState().state()).isNull()

            database.scanState().save(
                ScanStateEntity(lastSmsId = 5, lastMmsId = 2, classifierVersion = 1, completedAt = null),
            )
            database.scanState().save(
                ScanStateEntity(lastSmsId = 9, lastMmsId = 4, classifierVersion = 1, completedAt = 77),
            )

            assertThat(database.scanState().state())
                .isEqualTo(ScanStateEntity(lastSmsId = 9, lastMmsId = 4, classifierVersion = 1, completedAt = 77))
        }

    private suspend fun put(
        id: Long,
        thread: Long,
        category: String,
        at: Long,
        reason: String = "DEFAULT",
    ) = database.messageLabels().upsert(entity(id, thread, category, reason), messageDate = at)

    private fun entity(
        id: Long,
        thread: Long,
        category: String,
        reason: String,
    ) = MessageLabelEntity("SMS", id, thread, "BRAND", "HDFCBK", category, reason, 1f, null, 1, 0)

    private fun cache(thread: Long): Pair<String, Long>? =
        database.openHelper.readableDatabase
            .query("SELECT category, category_at FROM conversation_meta WHERE thread_id = $thread")
            .use { if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null }

    private fun labelOf(id: Long): Pair<String, String>? =
        database.openHelper.readableDatabase
            .query("SELECT category, reason FROM message_label WHERE provider_id = $id")
            .use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null }
}
