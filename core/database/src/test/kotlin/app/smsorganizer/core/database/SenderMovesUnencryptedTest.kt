package app.smsorganizer.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * "Move to..." and its undo (FR-S5, TC-UC-07, `02-architecture.md` §4.4), on
 * **UNENCRYPTED** Room (docs/07 §3.10).
 *
 * The undo is tested first and hardest: a move is three writes -- the override,
 * the sender's labels, and the cached category of the threads the sender is alone
 * in -- and an undo that put back only the first would leave a thread in the wrong
 * tab until something else wrote it, a state no other test reaches by accident.
 */
@RunWith(RobolectricTestRunner::class)
class SenderMovesUnencryptedTest {
    private lateinit var database: AppDatabase
    private val hdfc = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")
    private val icici = SenderBlockKey(SenderBlockKind.BRAND, "ICICIB")

    @Before
    fun open() {
        database = buildAppDatabase(ApplicationProvider.getApplicationContext<Context>(), "moves-test.db", null)
    }

    @After
    fun close() = database.close()

    // ---- Undo: every part of the move comes back --------------------------------

    @Test
    fun `undo puts the conversation's cached category and its date back exactly`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL", at = 100)
            val move = database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)
            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 100L)

            database.undoMove(move, now = 600)

            assertThat(cache(5)).isEqualTo("TRANSACTIONAL" to 100L)
        }

    @Test
    fun `undo of a move on a thread that had no cache row leaves it without a category`() =
        runBlocking<Unit> {
            // A label migrated from schema 1: no conversation_meta row exists for its thread.
            rawLabel(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            assertThat(cache(5)).isNull()

            val move = database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)
            assertThat(cache(5)?.first).isEqualTo("PROMOTIONAL")
            database.undoMove(move, now = 600)

            assertThat(cache(5)?.first).isNull()
        }

    @Test
    fun `undo puts the labels back exactly, reason and certainty included`() =
        runBlocking<Unit> {
            label(
                1,
                thread = 5,
                sender = hdfc,
                category = "TRANSACTIONAL",
                reason = "DLT_SUFFIX",
                confidence = 0.8f,
                otp = "1234",
            )
            val move = database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)

            database.undoMove(move, now = 600)

            assertThat(labelRow(1)).isEqualTo(listOf("TRANSACTIONAL", "DLT_SUFFIX", "0.8", "1234", "1"))
        }

    @Test
    fun `undo of a first move removes the override`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            val move = database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)
            assertThat(overrideOf(hdfc)).isEqualTo("PROMOTIONAL")

            database.undoMove(move, now = 600)

            assertThat(overrideOf(hdfc)).isNull()
        }

    @Test
    fun `undo of a second move brings back the first move's override`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)
            val second = database.moveSender(hdfc, Category.PERSONAL, now = 700)
            assertThat(second.previousOverride).isEqualTo(Category.PROMOTIONAL)

            database.undoMove(second, now = 800)

            assertThat(overrideOf(hdfc)).isEqualTo("PROMOTIONAL")
            assertThat(labelRow(1)[0]).isEqualTo("PROMOTIONAL")
        }

    // ---- The move itself ---------------------------------------------------------

    @Test
    fun `a move re-labels every label of that sender as the user's verdict, and only that sender's`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL", otp = "1234")
            label(2, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            label(3, thread = 6, sender = icici, category = "TRANSACTIONAL")

            database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)

            assertThat(labelRow(1)).isEqualTo(listOf("PROMOTIONAL", "USER_OVERRIDE", "1.0", "1234", "1"))
            assertThat(labelRow(2).take(2)).containsExactly("PROMOTIONAL", "USER_OVERRIDE").inOrder()
            assertThat(labelRow(3).take(2)).containsExactly("TRANSACTIONAL", "DEFAULT").inOrder()
        }

    @Test
    fun `a move writes the override, and the next message from the sender is read as moved`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")

            database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)

            assertThat(overrideOf(hdfc)).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `a move does not unblock a blocked sender`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            database.senderProfiles().block("BRAND", "HDFCBK", now = 1)

            database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)

            assertThat(database.senderProfiles().isBlocked("BRAND", "HDFCBK")).isTrue()
        }

    @Test
    fun `a move changes the cached category of the threads the sender is alone in, and not the date`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL", at = 100)

            database.moveSender(hdfc, Category.PROMOTIONAL, now = 500)

            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 100L)
        }

    @Test
    fun `a thread that another sender is also in keeps its cached category`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL", at = 100)
            label(2, thread = 5, sender = icici, category = "PROMOTIONAL", at = 200)

            database.moveSender(hdfc, Category.PERSONAL, now = 500)

            // The cache is the latest message's category; this thread's latest is not hdfc's.
            assertThat(cache(5)).isEqualTo("PROMOTIONAL" to 200L)
        }

    @Test
    fun `a move is all or nothing`() =
        runBlocking<Unit> {
            label(1, thread = 5, sender = hdfc, category = "TRANSACTIONAL")
            // The labels' update fails, after the override has been written.
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER no_relabel BEFORE UPDATE ON message_label BEGIN SELECT RAISE(ABORT, 'boom'); END",
            )

            assertThrows(
                Exception::class.java,
            ) { runBlocking { database.moveSender(hdfc, Category.PROMOTIONAL, now = 500) } }

            assertThat(overrideOf(hdfc)).isNull()
            assertThat(cache(5)?.first).isEqualTo("TRANSACTIONAL")
        }

    // ---- helpers -----------------------------------------------------------------

    // Every field of a label, each defaulted, so a test names only the ones it is about.
    @Suppress("LongParameterList")
    private suspend fun label(
        id: Long,
        thread: Long,
        sender: SenderBlockKey,
        category: String,
        reason: String = "DEFAULT",
        confidence: Float = 0.5f,
        otp: String? = null,
        at: Long = 0,
    ) = database.messageLabels().upsert(
        MessageLabelEntity("SMS", id, thread, sender.kind.name, sender.value, category, reason, confidence, otp, 1, 0),
        messageDate = at,
    )

    private fun rawLabel(
        id: Long,
        thread: Long,
        sender: SenderBlockKey,
        category: String,
    ) = database.openHelper.writableDatabase.execSQL(
        "INSERT INTO message_label VALUES ('SMS', $id, $thread, '${sender.kind.name}', '${sender.value}', " +
            "'$category', 'DEFAULT', 0.5, NULL, 1, 0)",
    )

    private fun cache(thread: Long): Pair<String?, Long?>? =
        database.openHelper.readableDatabase
            .query("SELECT category, category_at FROM conversation_meta WHERE thread_id = $thread")
            .use { c ->
                if (!c.moveToFirst()) {
                    null
                } else {
                    (if (c.isNull(0)) null else c.getString(0)) to (if (c.isNull(1)) null else c.getLong(1))
                }
            }

    private fun labelRow(id: Long): List<String?> =
        database.openHelper.readableDatabase
            .query(
                "SELECT category, reason, confidence, otp, classifier_version " +
                    "FROM message_label WHERE provider_id = $id",
            ).use { c ->
                c.moveToFirst()
                (0 until c.columnCount).map {
                    if (c.isNull(it)) {
                        null
                    } else if (it ==
                        CONFIDENCE
                    ) {
                        c.getFloat(it).toString()
                    } else {
                        c.getString(it)
                    }
                }
            }

    private companion object {
        const val CONFIDENCE = 2
    }

    private suspend fun overrideOf(sender: SenderBlockKey): String? =
        database.senderProfiles().overrideCategory(sender.kind.name, sender.value)
}
