package app.smsorganizer.core.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.Message
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * The inbox preview when the provider's thread snippet is blank (docs/04 §2).
 *
 * Another messaging app that holds the default SMS role owns the `threads` table and may not fill `snippet`, so the row
 * used to say
 * "Attachment" over a thread that opens with readable text. The repository now derives the preview from the **newest**
 * message of
 * the thread, SMS or MMS, sent or received -- and only when the provider's own snippet is blank. **Fails open**: a
 * message that cannot
 * be read leaves the snippet blank, which is what the row said before. Every address and text is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyConversationPreviewTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 100L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    private suspend fun TestScope.previewsOf(vararg threads: Long): List<String> =
        repository().observeConversations().let { flow ->
            var seen = emptyList<String>()
            flow.test {
                val all = awaitItem()
                seen = threads.map { id -> all.first { it.threadId == id }.snippet }
                cancelAndIgnoreRemainingEvents()
            }
            seen
        }

    // ---- the fault: a blank provider snippet over readable text ----

    @Test
    fun `a blank snippet over an SMS is that SMS's text`() =
        runTest {
            provider.conversations = listOf(conversation(7, date = 5_000L, snippet = ""))
            provider.messages = listOf(sms(7, date = 5_000L, body = "Rs.500 debited from a/c XX1234"))

            assertThat(previewsOf(7)).containsExactly("Rs.500 debited from a/c XX1234")
        }

    @Test
    fun `a blank snippet over an MMS is the text of its text parts`() =
        runTest {
            val mms = mms(7, dateSeconds = 5)
            provider.conversations = listOf(conversation(7, date = 5_000L, snippet = ""))
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "Your statement is ready"))

            assertThat(previewsOf(7)).containsExactly("Your statement is ready")
        }

    /**
     * Every MMS a phone builds also carries a SMIL layout part whose `text` is XML; it is not words and must never be
     * the preview.
     */
    @Test
    fun `the layout part of an MMS is not preview text`() =
        runTest {
            val mms = mms(7, dateSeconds = 5)
            provider.conversations = listOf(conversation(7, 5_000L, ""))
            provider.mmsMessages = listOf(mms)
            provider.mmsParts =
                listOf(
                    part(mms, "application/smil") + (Telephony.Mms.Part.TEXT to "<smil><body><par/></body></smil>"),
                    textPart(mms, "the words"),
                )

            assertThat(previewsOf(7)).containsExactly("the words")
        }

    /** An MMS in this table is seconds, an SMS milliseconds: "newest" has to compare like with like. */
    @Test
    fun `the newest message wins, from either table`() =
        runTest {
            val newerMms = mms(7, dateSeconds = 9)
            val newerSms = sms(8, date = 9_000L, body = "newer sms")
            provider.conversations = listOf(conversation(7, 9_000L, ""), conversation(8, 9_000L, ""))
            provider.messages = listOf(sms(7, date = 1_000L, body = "older sms"), newerSms)
            provider.mmsMessages = listOf(newerMms, mms(8, dateSeconds = 2))
            provider.mmsParts = listOf(textPart(newerMms, "newer mms"), textPart(provider.mmsMessages[1], "older mms"))

            assertThat(previewsOf(7, 8)).containsExactly("newer mms", "newer sms").inOrder()
        }

    @Test
    fun `a message the user sent is the newest like any other`() =
        runTest {
            provider.conversations = listOf(conversation(7, 6_000L, ""))
            // Newest first: the fake records the sort clause and does not apply it (`FakeTelephonyProvider`), as SQLite
            // would.
            provider.messages =
                listOf(
                    sms(7, date = 6_000L, body = "my answer", type = Telephony.Sms.MESSAGE_TYPE_SENT),
                    sms(7, date = 1_000L, body = "their question"),
                )

            assertThat(previewsOf(7)).containsExactly("my answer")
        }

    // ---- what must NOT change ----

    @Test
    fun `a snippet the provider did fill is never replaced`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, snippet = "the provider's own preview"))
            provider.messages = listOf(sms(7, date = 5_000L, body = "a different text"))

            assertThat(previewsOf(7)).containsExactly("the provider's own preview")
        }

    /** Both sides of blank: empty and whitespace-only are blank, one character is not. */
    @Test
    fun `an empty or whitespace snippet is blank and a one-character one is not`() =
        runTest {
            provider.conversations =
                listOf(conversation(7, 5_000L, ""), conversation(8, 5_000L, "  \n"), conversation(9, 5_000L, "x"))
            provider.messages = listOf(sms(7, 5_000L, "text 7"), sms(8, 5_000L, "text 8"), sms(9, 5_000L, "text 9"))

            assertThat(previewsOf(7, 8, 9)).containsExactly("text 7", "text 8", "x").inOrder()
        }

    /** "Attachment" is for a message that genuinely has no text: an older message's words must not stand in for it. */
    @Test
    fun `when the newest message has no text the snippet stays blank, whatever an older one said`() =
        runTest {
            val picture = mms(7, dateSeconds = 9)
            provider.conversations = listOf(conversation(7, 9_000L, ""))
            provider.messages = listOf(sms(7, date = 1_000L, body = "an older message with words"))
            provider.mmsMessages = listOf(picture)
            provider.mmsParts = listOf(imagePart(picture))

            assertThat(previewsOf(7)).containsExactly("")
        }

    @Test
    fun `a thread with no messages at all stays blank`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""))

            assertThat(previewsOf(7)).containsExactly("")
        }

    // ---- fail open ----

    @Test
    fun `a message that cannot be read leaves the snippet blank and the inbox still draws`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""), conversation(8, 4_000L, "kept"))
            provider.messages = listOf(sms(7, 5_000L, "text"))
            provider.failThreadMessageReads = SecurityException("READ_SMS revoked")

            assertThat(previewsOf(7, 8)).containsExactly("", "kept").inOrder()
        }

    /**
     * What a provider raises for a selection it will not run (the one-row-per-thread read, ADR-0037): a rejected
     * selection is an `IllegalArgumentException` or a `SQLiteException`, and either leaves the snippet blank and the
     * inbox drawing, never an exception out of the conversation list.
     */
    @Test
    fun `a selection the provider rejects leaves the snippet blank and the inbox still draws`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""), conversation(8, 4_000L, "kept"))
            provider.messages = listOf(sms(7, 5_000L, "text"))

            for (failure in listOf(IllegalArgumentException("invalid token"), SQLiteException("no such table"))) {
                provider.failThreadMessageReads = failure
                assertThat(previewsOf(7, 8)).containsExactly("", "kept").inOrder()
            }
        }

    /**
     * One repository across both emissions: the failure must not be cached, though the thread has not changed at all.
     */
    @Test
    fun `a failed read is not remembered, so the next emission derives it`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""))
            provider.messages = listOf(sms(7, 5_000L, "text"))
            provider.failThreadMessageReads = IllegalStateException("the provider returned no cursor")

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("")

                provider.failThreadMessageReads = null
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)

                assertThat(awaitItem().single().snippet).isEqualTo("text")
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- a provider that will not run the sub-select (ADR-0037, docs/07 row 2.8j-a) ----

    @Test
    fun `a provider that refuses the sub-select still gets previews`() =
        runTest {
            seedBothTables()
            provider.refuseSubSelects = true

            assertThat(previewsOf(7, 8)).containsExactly("newest sms", "newest mms").inOrder()
        }

    @Test
    fun `a provider that silently empties the sub-select still gets previews`() =
        runTest {
            seedBothTables()
            provider.emptySubSelectsFor = setOf("sms", "mms")

            assertThat(previewsOf(7, 8)).containsExactly("newest sms", "newest mms").inOrder()
        }

    @Test
    fun `what adb shell saw, sms emptied and mms refused, still gets previews`() =
        runTest {
            seedBothTables()
            provider.emptySubSelectsFor = setOf("sms")
            provider.refuseSubSelects = true

            assertThat(previewsOf(7, 8)).containsExactly("newest sms", "newest mms").inOrder()
        }

    /** AOSP's provider to a caller without the role: no cursor from `sms`, an exception from `mms`. */
    @Test
    fun `no cursor from sms and a refusal from mms still gets previews`() =
        runTest {
            seedBothTables()
            provider.noCursorSubSelectsFor = setOf("sms")
            provider.refuseSubSelects = true

            assertThat(previewsOf(7, 8)).containsExactly("newest sms", "newest mms").inOrder()
        }

    /** The role can be taken up while the process lives: a refusal is not held against the next read. */
    @Test
    fun `a refusal is not remembered, so the sub-select is asked again`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""))
            provider.messages = listOf(sms(7, 5_000L, "first"))
            provider.refuseSubSelects = true

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("first")

                provider.refuseSubSelects = false
                provider.queries.clear()
                provider.conversations = listOf(conversation(7, 6_000L, "", count = 2))
                provider.messages = listOf(sms(7, 6_000L, "second")) + provider.messages
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)

                assertThat(awaitItem().single().snippet).isEqualTo("second")
                val smsReads =
                    provider.queries.filter {
                        it.uri.authority == "sms" && it.selection.orEmpty().contains("${Telephony.Sms.THREAD_ID} IN")
                    }
                assertThat(smsReads.map { it.selection.orEmpty().contains("SELECT") }).containsExactly(true)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The last, short chunk goes through the plain read too. */
    @Test
    fun `a refused sub-select gets every preview past the chunk size`() =
        runTest {
            val count = PREVIEW_CHUNK + 1
            seedBlankThreads(count)
            provider.emptySubSelectsFor = setOf("sms", "mms")

            assertThat(previewsOf(1L, count.toLong())).containsExactly("text of 1", "text of $count").inOrder()
        }

    /** Thread 7's newest is an SMS, thread 8's an MMS; the older row of each is listed first, as no order is asked. */
    private fun seedBothTables() {
        val oldMms = mms(8, dateSeconds = 2)
        val newMms = mms(8, dateSeconds = 9)
        provider.conversations = listOf(conversation(7, 9_000L, ""), conversation(8, 9_000L, ""))
        provider.messages = listOf(sms(7, 1_000L, "old sms"), sms(7, 9_000L, "newest sms"), sms(8, 1_000L, "older"))
        provider.mmsMessages = listOf(oldMms, newMms)
        provider.mmsParts = listOf(textPart(oldMms, "old mms"), textPart(newMms, "newest mms"))
    }

    // ---- the cost: derived once per change, never stale ----

    /** The other exception the provider raises: a refusal. Both are fail-open and neither is remembered. */
    @Test
    fun `a refused read is not remembered either`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""))
            provider.messages = listOf(sms(7, 5_000L, "text"))
            provider.failThreadMessageReads = SecurityException("no permission")

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("")

                provider.failThreadMessageReads = null
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)

                assertThat(awaitItem().single().snippet).isEqualTo("text")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The cache entry is stale when **either** the date or the count moved: each alone, with the other unchanged. */
    @Test
    fun `a change of the message count alone, or of the date alone, makes the entry stale`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, "", count = 1))
            provider.messages = listOf(sms(7, 5_000L, "first"))

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("first")

                // Same date, one more message (a second in the same millisecond, or a count that moved).
                provider.messages = listOf(sms(7, 5_000L, "same date, newer row")) + provider.messages
                provider.conversations = listOf(conversation(7, 5_000L, "", count = 2))
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                assertThat(awaitItem().single().snippet).isEqualTo("same date, newer row")

                // Same count, a later date (a message replaced by a newer one).
                provider.messages = listOf(sms(7, 9_000L, "later date")) + provider.messages
                provider.conversations = listOf(conversation(7, 9_000L, "", count = 2))
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                assertThat(awaitItem().single().snippet).isEqualTo("later date")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a new message changes the preview, and an unchanged thread is not read again`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, "", count = 1))
            provider.messages = listOf(sms(7, 5_000L, "first"))

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("first")
                val readsAfterFirst = threadMessageReads()

                // A change that does not touch this thread (another thread's flag, a re-query): the answer is
                // remembered.
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                assertThat(awaitItem().single().snippet).isEqualTo("first")
                assertThat(threadMessageReads()).isEqualTo(readsAfterFirst)

                // A new message: the thread's date and count move, and the preview must follow.
                provider.messages = listOf(sms(7, 8_000L, "second")) + provider.messages
                provider.conversations = listOf(conversation(7, 8_000L, "", count = 2))
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)
                assertThat(awaitItem().single().snippet).isEqualTo("second")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * What decides "newest" inside one table is the clause asked for, since the fake does not sort: both tables must
     * ask `date DESC`.
     */
    @Test
    fun `each table is asked for the newest message first`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""))
            provider.messages = listOf(sms(7, 5_000L, "text"))

            previewsOf(7)

            val orders =
                provider.queries
                    .filter { it.selection?.contains(Telephony.Sms.THREAD_ID) == true }
                    .map { it.uri.authority to it.sortOrder }
            assertThat(orders).contains("sms" to "${Telephony.Sms.DATE} DESC")
            assertThat(orders).contains("mms" to "${Telephony.Mms.DATE} DESC")
        }

    // ---- the cost: per emission, not per thread (docs/04 §2; 175 blank threads measured on the owner's phone) ----

    /** The preview queries of one emission: everything except the conversation list and the unread counts. */
    private fun previewQueries() =
        provider.queries.filter { query ->
            val selection = query.selection.orEmpty()
            selection.contains(" IN (")
        }

    /** Threads 1..[count], each blank, each with one SMS whose text names its thread. */
    private fun seedBlankThreads(count: Int) {
        provider.conversations = (1L..count).map { conversation(it, date = 5_000L, snippet = "") }
        provider.messages = (1L..count).map { sms(it, date = 5_000L, body = "text of $it") }
    }

    @Test
    fun `a hundred and seventy-five blank threads cost four queries, not five hundred and twenty-five`() =
        runTest {
            seedBlankThreads(175)
            val previews = previewsOf(1, 88, 175)

            assertThat(previews).containsExactly("text of 1", "text of 88", "text of 175").inOrder()
            // These threads hold no MMS, so the empty sub-select answer is checked once by a plain read (ADR-0037).
            assertThat(previewQueries().map { it.uri.authority }).containsExactly("sms", "mms", "mms", "sms").inOrder()
            // Nothing asks about one thread by itself any more.
            assertThat(provider.queries.filter { it.selection.orEmpty().contains("${Telephony.Sms.THREAD_ID} = ?") })
                .isEmpty()
        }

    /** The last, short chunk is a real query: a thread count just over the chunk size must still get its preview. */
    @Test
    fun `a thread count just over the chunk size gets every preview, the last chunk included`() =
        runTest {
            val count = PREVIEW_CHUNK + 1
            seedBlankThreads(count)

            val previews = previewsOf(1L, PREVIEW_CHUNK.toLong(), count.toLong())

            assertThat(previews).containsExactly("text of 1", "text of $PREVIEW_CHUNK", "text of $count").inOrder()
            assertThat(previewQueries().count { it.uri.authority == "sms" && it.sortOrder != null }).isEqualTo(2)
        }

    /** SQLite binds at most 999 variables in one statement: a chunk above it crashes on a big inbox. */
    @Test
    fun `a chunk stays under SQLite's limit of 999 variables`() {
        assertThat(PREVIEW_CHUNK).isAtMost(999)
        assertThat(PREVIEW_CHUNK).isGreaterThan(0)
    }

    /** The queries that find the newest row read no text: only the thread, the row and the date. */
    @Test
    fun `finding the newest message of each thread reads no body and no part`() =
        runTest {
            seedBlankThreads(3)
            previewsOf(1, 2, 3)

            val finders = provider.queries.filter { it.selection.orEmpty().contains("${Telephony.Sms.THREAD_ID} IN") }
            assertThat(finders).isNotEmpty()
            for (finder in finders) {
                assertThat(finder.projection).doesNotContain(Telephony.Sms.BODY)
                assertThat(finder.projection).doesNotContain(Telephony.Mms.Part.TEXT)
            }
        }

    /** Exactly at the size: one chunk, no empty second query. */
    @Test
    fun `a thread count exactly the chunk size is one chunk`() =
        runTest {
            seedBlankThreads(PREVIEW_CHUNK)

            previewsOf(1L, PREVIEW_CHUNK.toLong())

            assertThat(previewQueries().count { it.uri.authority == "sms" && it.sortOrder != null }).isEqualTo(1)
        }

    /** The newest per thread, with an older message present (the fake does not sort: seeded newest first). */
    @Test
    fun `with several messages in a thread the newest one is the one read`() =
        runTest {
            provider.conversations = listOf(conversation(7, date = 9_000L, snippet = ""), conversation(8, 9_000L, ""))
            provider.messages =
                listOf(
                    sms(7, date = 9_000L, body = "newest of seven"),
                    sms(7, date = 1_000L, body = "oldest of seven"),
                    sms(8, date = 8_000L, body = "newest of eight"),
                    sms(8, date = 2_000L, body = "oldest of eight"),
                )

            assertThat(previewsOf(7, 8)).containsExactly("newest of seven", "newest of eight").inOrder()
        }

    @Test
    fun `on one date the SMS wins over the MMS`() =
        runTest {
            val mms = mms(7, dateSeconds = 5)
            provider.conversations = listOf(conversation(7, date = 5_000L, snippet = ""))
            provider.messages = listOf(sms(7, date = 5_000L, body = "the sms"))
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "the mms"))

            assertThat(previewsOf(7)).containsExactly("the sms")
        }

    @Test
    fun `a thread with no message in either table is blank, and the others still get theirs`() =
        runTest {
            provider.conversations = listOf(conversation(7, 5_000L, ""), conversation(8, 5_000L, ""))
            provider.messages = listOf(sms(8, date = 5_000L, body = "eight"))

            assertThat(previewsOf(7, 8)).containsExactly("", "eight").inOrder()
        }

    /** The text is fetched by the winning row's id: an older message of the same thread must never be read instead. */
    @Test
    fun `the text is taken from the winning row, not from any message of the thread`() =
        runTest {
            val newer = mms(7, dateSeconds = 9)
            val older = mms(7, dateSeconds = 1)
            provider.conversations = listOf(conversation(7, date = 9_000L, snippet = ""))
            provider.mmsMessages = listOf(newer, older)
            provider.mmsParts = listOf(textPart(older, "older words"), imagePart(newer))

            // The newest has no text: blank, and the older one's words do not stand in (P5, through the id query).
            assertThat(previewsOf(7)).containsExactly("")
            val textQueryArguments = provider.queries.filter { it.uri.pathSegments == listOf("part") }
            assertThat(textQueryArguments).hasSize(1)
        }

    private fun threadMessageReads() =
        provider.queries.count {
            it.selection?.contains(Telephony.Sms.THREAD_ID) == true && it.uri.authority != null &&
                it.sortOrder != null
        }

    private fun conversation(
        threadId: Long,
        date: Long,
        snippet: String,
        count: Int = 1,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to threadId,
        Telephony.ThreadsColumns.DATE to date,
        Telephony.ThreadsColumns.SNIPPET to snippet,
        Telephony.ThreadsColumns.MESSAGE_COUNT to count,
        Telephony.ThreadsColumns.READ to 1,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )

    private fun sms(
        threadId: Long,
        date: Long,
        body: String,
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to date,
        Telephony.Sms.TYPE to type,
        Telephony.Sms.READ to 1,
        Telephony.Sms.SEEN to 1,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mms(
        threadId: Long,
        dateSeconds: Long,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to nextId++,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to dateSeconds,
        Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
        Telephony.Mms.READ to 1,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun textPart(
        mms: Map<String, Any?>,
        text: String,
    ) = part(mms, "text/plain") + (Telephony.Mms.Part.TEXT to text)

    private fun imagePart(mms: Map<String, Any?>) = part(mms, "image/jpeg")

    private fun part(
        mms: Map<String, Any?>,
        contentType: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to nextId++,
        Telephony.Mms.Part.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Part.CONTENT_TYPE to contentType,
    )

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun contentResolver() = ApplicationProvider.getApplicationContext<Context>().contentResolver
}
