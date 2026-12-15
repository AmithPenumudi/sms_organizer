package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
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
 * The bulk actions of selection mode, against the provider (step 1.7d,
 * **TC-SEL-01, TC-SEL-02, TC-SEL-03**).
 *
 * Through a real `ContentResolver` with [FakeTelephonyProvider] behind it, for
 * the reason the rest of this package does it: the whole of this feature is
 * which uri is asked, an `IN (...)` selection and which flags a write sets, and
 * a fake repository would test none of those. The fake evaluates `IN (?, ?)`
 * itself, so a selection that would take the wrong rows fails here rather than
 * on a phone.
 *
 * Every address is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryBulkActionsTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a bulk delete takes the messages named and leaves their neighbours`() =
        runTest {
            provider.messages = listOf(sms(id = 1), sms(id = 2), sms(id = 3))

            repository().deleteMessages(
                listOf(
                    MessageRef(id = 1, kind = MessageKind.SMS),
                    MessageRef(id = 3, kind = MessageKind.SMS),
                ),
            )

            assertThat(provider.messages.map { it[Telephony.Sms._ID] }).containsExactly(2L)
        }

    @Test
    fun `an id is not enough, because the same number is a message in each table`() =
        runTest {
            provider.messages = listOf(sms(id = 4))
            provider.mmsMessages = listOf(mms(id = 4))

            repository().deleteMessages(listOf(MessageRef(id = 4, kind = MessageKind.SMS)))

            // The point of MessageRef (1.6a). An id alone would have taken the
            // photo as well, and a selection of one text message would have
            // silently cost the user an image they never selected.
            assertThat(provider.messages).isEmpty()
            assertThat(provider.mmsMessages.map { it[Telephony.Mms._ID] }).containsExactly(4L)
        }

    @Test
    fun `a selection of only photos sends no SMS statement`() =
        runTest {
            provider.messages = listOf(sms(id = 1))
            provider.mmsMessages = listOf(mms(id = 1))

            repository().deleteMessages(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))

            // One statement, not two. `IN ()` is a syntax error rather than an
            // empty match, so the guard is load-bearing and not tidiness.
            assertThat(provider.deletes.map { it.uri }).containsExactly(Telephony.Mms.CONTENT_URI)
        }

    /**
     * The mirror of the case above, and the one the repository reaches far more
     * often: almost every selection is text only, so `mmsSource` is handed an
     * empty list on almost every delete.
     *
     * Both directions are needed because the two guards are separate lines in
     * separate files. docs/07 claimed this whole row covered "an empty list
     * writing nothing at all" while only the SMS side was asserted -- found by
     * auditing the claim against the test names rather than by reading the
     * prose, the same way 1.7d found TC-SEL-04 unasserted.
     */
    @Test
    fun `a selection of only text messages sends no MMS statement`() =
        runTest {
            provider.messages = listOf(sms(id = 1))
            provider.mmsMessages = listOf(mms(id = 1))

            repository().deleteMessages(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))

            assertThat(provider.deletes.map { it.uri }).containsExactly(Telephony.Sms.CONTENT_URI)
        }

    @Test
    fun `marking a selection of only text messages read sends no MMS statement`() =
        runTest {
            provider.messages = listOf(sms(id = 1, read = 0))
            provider.mmsMessages = listOf(mms(id = 1, read = 0))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))

            // The read path has its own pair of guards, one per data source,
            // and the delete path's tests say nothing about them.
            assertThat(provider.updates.map { it.uri }).containsExactly(Telephony.Sms.CONTENT_URI)
        }

    @Test
    fun `marking a selection of only photos read sends no SMS statement`() =
        runTest {
            provider.messages = listOf(sms(id = 1, read = 0))
            provider.mmsMessages = listOf(mms(id = 1, read = 0))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))

            assertThat(provider.updates.map { it.uri }).containsExactly(Telephony.Mms.CONTENT_URI)
        }

    @Test
    fun `a photo's delete is sent to the mms table, where its files hang off`() =
        runTest {
            provider.mmsMessages = listOf(mms(id = 1))

            repository().deleteMessages(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))

            // Not the mms-sms union view: the parts hang off this table and the
            // files behind `part._data` hang off those, and which uri is asked
            // is the only influence this app has over a deleted photo's bytes
            // (docs/04 §2.1, docs/07 §7.2 row 1.6c-a).
            assertThat(provider.deletes.single().uri).isEqualTo(Telephony.Mms.CONTENT_URI)
        }

    @Test
    fun `marking a selection read sets read and seen on a text message`() =
        runTest {
            provider.messages = listOf(sms(id = 1, read = 0))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))

            val update = provider.updates.single { it.uri == Telephony.Sms.CONTENT_URI }
            // Both flags and never one: `read` is what the inbox shows in bold,
            // `seen` is what suppresses the system's own badge, and the default
            // SMS app owns both (docs/04 §2).
            assertThat(update.values.getAsInteger(Telephony.Sms.READ)).isEqualTo(1)
            assertThat(update.values.getAsInteger(Telephony.Sms.SEEN)).isEqualTo(1)
        }

    @Test
    fun `marking a selection read sets read on a photo and leaves seen alone`() =
        runTest {
            provider.mmsMessages = listOf(mms(id = 1, read = 0))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))

            val update = provider.updates.single { it.uri == Telephony.Mms.CONTENT_URI }
            assertThat(update.values.getAsInteger(Telephony.Mms.READ)).isEqualTo(1)
            // `seen` is set once per message when we notify about it, not here.
            assertThat(update.values.containsKey(Telephony.Mms.SEEN)).isFalse()
        }

    @Test
    fun `a message that is already read is not rewritten`() =
        runTest {
            provider.messages = listOf(sms(id = 1, read = 1))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.SMS)))

            // The selection carries the filter, so the provider does the
            // excluding. A no-op update still notifies the ContentObserver, and
            // every open query would re-run for a write that changed nothing.
            val update = provider.updates.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(update.selection).contains("${Telephony.Sms.READ} = ?")
            assertThat(update.args).contains("0")
        }

    @Test
    fun `a photo that is already read is not rewritten`() =
        runTest {
            provider.mmsMessages = listOf(mms(id = 1, read = 1))

            repository().markMessagesRead(listOf(MessageRef(id = 1, kind = MessageKind.MMS)))

            // The same filter the text table carries, asserted separately
            // because it is a separate statement against a separate uri: the
            // SMS case passing says nothing about this one. A no-op update
            // still notifies the ContentObserver and re-runs every open query.
            val update = provider.updates.single { it.uri == Telephony.Mms.CONTENT_URI }
            assertThat(update.selection).contains("${Telephony.Mms.READ} = ?")
            assertThat(update.args).contains("0")
        }

    /**
     * *Mark everything read* sweeps the rows that are **unread**, and `read` is
     * the column that says so. `seen` is a different fact -- whether the system
     * badge has been suppressed -- and `markSeen` owns it.
     *
     * The row that separates the two is one that is read but unseen. Keyed on
     * `read` it is left alone, because there is nothing to mark; keyed on `seen`
     * the sweep would reach in and set `seen` on a message nobody has dismissed.
     */
    @Test
    fun `mark everything read sweeps what is unread, not what is unseen`() =
        runTest {
            provider.messages =
                listOf(
                    sms(id = 1, read = 0),
                    sms(id = 2, read = 1).plus(Telephony.Sms.SEEN to 0),
                )

            repository().markAllRead()

            assertThat(provider.messages.map { it[Telephony.Sms.READ] }).containsExactly(1, 1)
            assertThat(provider.messages.map { it[Telephony.Sms.SEEN] }).containsExactly(1, 0)
            val update = provider.updates.single { it.uri == Telephony.Sms.CONTENT_URI }
            assertThat(update.selection).contains("${Telephony.Sms.READ} = ?")
        }

    @Test
    fun `mark everything read names no thread`() =
        runTest {
            repository().markAllRead()

            assertThat(provider.updates).hasSize(2)
            provider.updates.forEach { update ->
                // Not one statement per thread: there is no list of threads for
                // a message arriving mid-sweep to be missing from.
                assertThat(update.selection).doesNotContain(Telephony.Sms.THREAD_ID)
            }
        }

    @Test
    fun `mark everything read crosses threads and both tables`() =
        runTest {
            provider.messages = listOf(sms(id = 1, threadId = 7, read = 0), sms(id = 2, threadId = 9, read = 0))
            provider.mmsMessages = listOf(mms(id = 1, threadId = 11, read = 0))

            repository().markAllRead()

            assertThat(provider.messages.map { it[Telephony.Sms.READ] }).containsExactly(1, 1)
            assertThat(provider.mmsMessages.map { it[Telephony.Mms.READ] }).containsExactly(1)
        }

    // ---- rows with no text belong to another app (RCS placeholders) and are not this app's to mark read ----

    /**
     * An unread placeholder, as another messaging app writes it: a time, an unread flag, the sender's id, and no text.
     */
    private fun stub(
        id: Long,
        body: Any?,
        read: Int = 0,
    ) = sms(id = id, threadId = 40 + id, read = read) + (Telephony.Sms.BODY to body) +
        (Telephony.Sms.ADDRESS to "nbsgmy27mjqwy3tf")

    @Test
    fun `mark everything read leaves an unread row with an empty body unread -- it is another app's placeholder`() =
        runTest {
            provider.messages = listOf(sms(id = 1, read = 0), stub(id = 2, body = ""))

            repository().markAllRead()

            assertThat(provider.messages.map { it[Telephony.Sms.READ] }).containsExactly(1, 0).inOrder()
            // seen too: `markSeen` suppresses the system badge, which is the same app's state.
            assertThat(provider.messages.map { it[Telephony.Sms.SEEN] }).containsExactly(1, 0).inOrder()
        }

    /** SQL: `body != ''` is not true of a NULL body, and a real provider may hold either spelling of "no text". */
    @Test
    fun `and so does one whose body is null`() =
        runTest {
            provider.messages = listOf(stub(id = 1, body = null), sms(id = 2, read = 0))

            repository().markAllRead()

            assertThat(provider.messages.map { it[Telephony.Sms.READ] }).containsExactly(0, 1).inOrder()
        }

    /**
     * The other direction: a real message in a thread that also holds a placeholder is still swept, and so is a
     * one-character one.
     */
    @Test
    fun `a message with any text at all is still marked read, beside a placeholder`() =
        runTest {
            provider.messages =
                listOf(
                    stub(id = 1, body = ""),
                    sms(id = 2, threadId = 41, read = 0),
                    sms(id = 3, threadId = 9, read = 0) + (Telephony.Sms.BODY to " "),
                    sms(id = 4, threadId = 9, read = 0) + (Telephony.Sms.BODY to "x"),
                )

            repository().markAllRead()

            assertThat(provider.messages.map { it[Telephony.Sms.READ] }).containsExactly(0, 1, 1, 1).inOrder()
        }

    @Test
    fun `a placeholder that is already read is left exactly as it is`() =
        runTest {
            provider.messages = listOf(stub(id = 1, body = "", read = 1).plus(Telephony.Sms.SEEN to 0))

            repository().markAllRead()

            assertThat(provider.messages.single()[Telephony.Sms.READ]).isEqualTo(1)
            assertThat(provider.messages.single()[Telephony.Sms.SEEN]).isEqualTo(0)
        }

    /** The picture-message half has no body column and must not have been given the condition: it still sweeps. */
    @Test
    fun `the sweep of picture messages is not affected by the rule about text`() =
        runTest {
            provider.messages = listOf(stub(id = 1, body = ""))
            provider.mmsMessages = listOf(mms(id = 1, threadId = 11, read = 0))

            repository().markAllRead()

            assertThat(provider.mmsMessages.map { it[Telephony.Mms.READ] }).containsExactly(1)
            assertThat(provider.messages.single()[Telephony.Sms.READ]).isEqualTo(0)
        }

    private fun context() = ApplicationProvider.getApplicationContext<Context>()

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            context(),
            StandardTestDispatcher(testScheduler),
        )

    private fun sms(
        id: Long,
        threadId: Long = THREAD,
        read: Int = 1,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to id,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to "Your parcel is out for delivery",
        Telephony.Sms.DATE to 1_700_000_000_000L,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to read,
        Telephony.Sms.SEEN to read,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mms(
        id: Long,
        threadId: Long = THREAD,
        read: Int = 1,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to id,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to 1_700_000_000L,
        Telephony.Mms.MESSAGE_BOX to Telephony.Mms.MESSAGE_BOX_INBOX,
        Telephony.Mms.READ to read,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private companion object {
        const val THREAD = 7L
    }
}
