package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.Conversation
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
 * A thread whose newest message is an unsent draft (FR-M6, docs/04 §2). The provider's snippet is the draft's words
 * with nothing to say they were never sent, so the repository marks the row. Every address and text is synthetic
 * (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyDraftPreviewTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 100L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a thread holding only a draft is marked, and its preview is the draft's text`() =
        runTest {
            provider.conversations = listOf(thread(7, snippet = "Running late"))
            provider.messages = listOf(draft(7, date = 5_000L, body = "Running late"))

            val row = rows().single()

            assertThat(row.isDraft).isTrue()
            assertThat(row.snippet).isEqualTo("Running late")
        }

    /** Another app owns the `threads` table, so its snippet may not be the draft's words. */
    @Test
    fun `the words marked as a draft are the draft's, whatever the provider's snippet says`() =
        runTest {
            provider.conversations = listOf(thread(7, snippet = "Are you coming?"), thread(8, snippet = ""))
            provider.messages =
                listOf(
                    draft(7, date = 9_000L, body = "On my way"),
                    sms(7, date = 1_000L, body = "Are you coming?"),
                    draft(8, date = 9_000L, body = "Yes"),
                )

            assertThat(rows().map { it.isDraft to it.snippet }).containsExactly(true to "On my way", true to "Yes")
        }

    @Test
    fun `an older draft under a newer message marks nothing`() =
        runTest {
            provider.conversations = listOf(thread(7, snippet = "Never mind, I found it"))
            provider.messages =
                listOf(
                    sms(7, date = 9_000L, body = "Never mind, I found it"),
                    draft(7, date = 1_000L, body = "Have you seen"),
                )

            val row = rows().single()

            assertThat(row.isDraft).isFalse()
            assertThat(row.snippet).isEqualTo("Never mind, I found it")
        }

    /** An MMS in this table is seconds, an SMS milliseconds: "newest" has to compare like with like. */
    @Test
    fun `an MMS draft counts, and newest is judged across both tables`() =
        runTest {
            val newerDraft = mms(7, dateSeconds = 9, box = Telephony.Mms.MESSAGE_BOX_DRAFTS)
            val olderDraft = mms(8, dateSeconds = 2, box = Telephony.Mms.MESSAGE_BOX_DRAFTS)
            provider.conversations = listOf(thread(7, snippet = ""), thread(8, snippet = "newer sms"))
            provider.messages = listOf(sms(7, date = 1_000L, body = "older sms"), sms(8, 9_000L, "newer sms"))
            provider.mmsMessages = listOf(newerDraft, olderDraft)
            provider.mmsParts = listOf(textPart(newerDraft, "look at this"), textPart(olderDraft, "old picture"))

            assertThat(rows().map { it.isDraft to it.snippet })
                .containsExactly(true to "look at this", false to "newer sms")
                .inOrder()
        }

    @Test
    fun `an inbox with no draft asks for the drafts and nothing more`() =
        runTest {
            provider.conversations = listOf(thread(7, snippet = "hello"))
            provider.messages = listOf(sms(7, date = 5_000L, body = "hello"))

            assertThat(rows().single().isDraft).isFalse()
            assertThat(provider.queries.filter { it.selection.orEmpty().contains(" IN (") }).isEmpty()
        }

    /** The phone this was found on refuses the one-row-per-thread sub-select, so this read must not use it. */
    @Test
    fun `drafts are marked on a provider that refuses sub-selects`() =
        runTest {
            val newerDraft = mms(8, dateSeconds = 9, box = Telephony.Mms.MESSAGE_BOX_DRAFTS)
            provider.conversations = listOf(thread(7, snippet = "Running late"), thread(8, snippet = ""))
            provider.messages = listOf(draft(7, date = 5_000L, body = "Running late"), sms(8, 1_000L, "older sms"))
            provider.mmsMessages = listOf(newerDraft)
            provider.mmsParts = listOf(textPart(newerDraft, "look at this"))
            provider.refuseSubSelects = true

            assertThat(rows().map { it.isDraft to it.snippet })
                .containsExactly(true to "Running late", true to "look at this")
                .inOrder()
        }

    /** As the preview's own read (docs/04 §2): the list still draws, unmarked, and nothing is thrown out of it. */
    @Test
    fun `a failed read leaves the row as the provider had it`() =
        runTest {
            provider.conversations = listOf(thread(7, snippet = "the provider's own"))
            provider.messages = listOf(draft(7, date = 5_000L, body = "the draft"))
            provider.failThreadMessageReads = SecurityException("READ_SMS revoked")

            val row = rows().single()

            assertThat(row.isDraft).isFalse()
            assertThat(row.snippet).isEqualTo("the provider's own")
        }

    private suspend fun TestScope.rows(): List<Conversation> {
        val repository =
            TelephonyMessageRepository(
                ApplicationProvider.getApplicationContext<Context>(),
                StandardTestDispatcher(testScheduler),
            )
        var rows = emptyList<Conversation>()
        repository.observeConversations().test {
            rows = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        return rows
    }

    private fun thread(
        id: Long,
        snippet: String,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to id,
        Telephony.ThreadsColumns.DATE to 9_000L,
        Telephony.ThreadsColumns.SNIPPET to snippet,
        Telephony.ThreadsColumns.MESSAGE_COUNT to 1,
        Telephony.ThreadsColumns.READ to 1,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )

    private fun draft(
        threadId: Long,
        date: Long,
        body: String,
    ) = sms(threadId, date, body, type = Telephony.Sms.MESSAGE_TYPE_DRAFT)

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
    )

    private fun mms(
        threadId: Long,
        dateSeconds: Long,
        box: Int,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to nextId++,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to dateSeconds,
        Telephony.Mms.MESSAGE_BOX to box,
        Telephony.Mms.READ to 1,
    )

    private fun textPart(
        mms: Map<String, Any?>,
        text: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to nextId++,
        Telephony.Mms.Part.MSG_ID to mms.getValue(Telephony.Mms._ID),
        Telephony.Mms.Part.CONTENT_TYPE to "text/plain",
        Telephony.Mms.Part.TEXT to text,
    )
}
