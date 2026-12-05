package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import android.provider.Telephony.ThreadsColumns.RECIPIENT_IDS
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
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
 * TC-READ-01 and TC-READ-02 (docs/07 §3.6) at the repository level, plus the
 * re-query behaviour docs/03 §3.3 specifies.
 *
 * The catalog puts TC-READ on an emulator with a seeded provider. These run the
 * same assertions on Robolectric so they fail in CI on every push; the
 * emulator-level versions arrive with the inbox screen in 1.2b, where there is a
 * list to observe rather than a Flow. TC-READ-05 is not here: it needs an MMS
 * row, and step 1.2 reads SMS only.
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 1L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        // Robolectric has no Telephony provider, so ours answers both authorities
        // the repository reads: conversations live under mms-sms, messages under sms.
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `conversations arrive newest first with their snippet and unread flag`() =
        runTest {
            provider.conversations =
                listOf(
                    conversationRow(threadId = 8, date = 5_000L, snippet = "newer", messageCount = 1, read = 0),
                    conversationRow(threadId = 7, date = 1_000L, snippet = "older", messageCount = 2, read = 1),
                )

            repository().observeConversations().test {
                val conversations = awaitItem()

                assertThat(conversations.map { it.threadId }).containsExactly(8L, 7L).inOrder()
                assertThat(conversations.first().snippet).isEqualTo("newer")
                assertThat(conversations.first().isRead).isFalse()
                assertThat(conversations.last().messageCount).isEqualTo(2)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `only the asked-for thread's messages are returned`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7, body = "mine"),
                    messageRow(threadId = 9, body = "someone else's"),
                )

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().map { it.body }).containsExactly("mine")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a message carries its box, read flag and SIM`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7, type = Telephony.Sms.MESSAGE_TYPE_SENT) +
                        mapOf(Telephony.Sms.READ to 1, Telephony.Sms.SUBSCRIPTION_ID to 2),
                )

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.box).isEqualTo(MessageBox.SENT)
                assertThat(message.isRead).isTrue()
                assertThat(message.subscriptionId).isEqualTo(2)
                assertThat(message.address).isEqualTo("AX-HDFCBK-T")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The `status` column is the only thing that says a sent message arrived
     * (docs/04 §2), and the conversation screen draws a delivered bubble from
     * it. Read by range rather than by equality, the way `SmsStatusReceiver`
     * maps the report it comes from: another SMS app writes the raw TP-Status
     * and ours writes `STATUS_COMPLETE`, and both have to read the same.
     */
    @Test
    fun `a delivery report on the row reaches the message`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7, type = Telephony.Sms.MESSAGE_TYPE_SENT) +
                        mapOf(Telephony.Sms.STATUS to Telephony.Sms.STATUS_COMPLETE),
                )

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().delivery).isEqualTo(DeliveryStatus.DELIVERED)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a report that says it never arrived is not delivered`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7, type = Telephony.Sms.MESSAGE_TYPE_SENT) +
                        mapOf(Telephony.Sms.STATUS to Telephony.Sms.STATUS_FAILED),
                )

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().delivery).isEqualTo(DeliveryStatus.NOT_DELIVERED)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a report the service centre is still retrying is neither`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7, type = Telephony.Sms.MESSAGE_TYPE_SENT) +
                        mapOf(Telephony.Sms.STATUS to Telephony.Sms.STATUS_PENDING),
                )

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().delivery).isEqualTo(DeliveryStatus.PENDING)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * Every received message, and every sent one before its report arrives, has
     * no `status` -- the provider stores -1, and an OEM build can leave the
     * column null outright. Either must read as "nothing is known", because
     * `getInt` on a null column returns 0, which is `STATUS_COMPLETE`: the
     * careless reading would put "Delivered" under every message in the inbox.
     */
    @Test
    fun `no status at all is not a delivery`() =
        runTest {
            provider.messages =
                listOf(
                    messageRow(threadId = 7) + mapOf(Telephony.Sms.STATUS to Telephony.Sms.STATUS_NONE),
                    messageRow(threadId = 7) + mapOf(Telephony.Sms.STATUS to null),
                )

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().map { it.delivery })
                    .containsExactly(DeliveryStatus.NONE, DeliveryStatus.NONE)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a message type this Android has and we do not becomes UNKNOWN`() =
        runTest {
            provider.messages = listOf(messageRow(threadId = 7, type = 99))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().box).isEqualTo(MessageBox.UNKNOWN)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a null body or address reads as empty instead of crashing`() =
        runTest {
            provider.messages = listOf(messageRow(threadId = 7, body = null, address = null))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.body).isEmpty()
                assertThat(message.address).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `recipient ids are split from the provider's space-separated list`() =
        runTest {
            provider.conversations =
                listOf(
                    conversationRow(threadId = 7, date = 1L) +
                        (Telephony.ThreadsColumns.RECIPIENT_IDS to "4 9 11"),
                )

            repository().observeConversations().test {
                assertThat(awaitItem().single().recipientIds).containsExactly(4L, 9L, 11L).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** docs/03 §3.3: the Flow re-emits when the provider changes. */
    @Test
    fun `a change to the provider re-emits`() =
        runTest {
            provider.conversations = listOf(conversationRow(7, 1_000L, "first", 1, 1))

            repository().observeConversations().test {
                assertThat(awaitItem().single().snippet).isEqualTo("first")

                provider.conversations = listOf(conversationRow(7, 2_000L, "second", 2, 0))
                contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null)

                assertThat(awaitItem().single().snippet).isEqualTo("second")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * docs/03 §3.3: one incoming SMS can fire the observer several times, and
     * re-running the query for each is wasted work the UI sees as a flicker.
     */
    @Test
    fun `a burst of changes costs one re-query, not one per change`() =
        runTest {
            provider.conversations = listOf(conversationRow(7, 1_000L, "first", 1, 1))

            repository().observeConversations().test {
                awaitItem()
                // Conversation reads, not queries: one read now resolves addresses too.
                val readsSoFar = provider.conversationReads()

                repeat(times = 5) { contentResolver().notifyChange(Telephony.MmsSms.CONTENT_URI, null) }
                awaitItem()

                assertThat(provider.conversationReads() - readsSoFar).isEqualTo(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The dispatcher has to share the test's scheduler, or the debounce in
     * `observe` waits on a clock `runTest` never advances and the test hangs.
     */
    @Test
    fun `a conversation's addresses are resolved through the canonical-addresses table`() =
        runTest {
            provider.conversations =
                listOf(conversationRow(threadId = 7, date = 1L) + (Telephony.ThreadsColumns.RECIPIENT_IDS to "4 9"))
            provider.canonicalAddresses = mapOf(4L to "+919876500000", 9L to "AX-HDFCBK-T")

            repository().observeConversations().test {
                assertThat(awaitItem().single().addresses)
                    .containsExactly("+919876500000", "AX-HDFCBK-T")
                    .inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A thread whose recipient row has gone shows what is left, not a blank. */
    @Test
    fun `a recipient id with no canonical address is left out`() =
        runTest {
            provider.conversations =
                listOf(conversationRow(threadId = 7, date = 1L) + (Telephony.ThreadsColumns.RECIPIENT_IDS to "4 9"))
            provider.canonicalAddresses = mapOf(9L to "AX-HDFCBK-T")

            repository().observeConversations().test {
                assertThat(awaitItem().single().addresses).containsExactly("AX-HDFCBK-T")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The table is read once for the whole list. Reading it per thread would be
     * the N+1 query that makes an inbox of 200 threads 201 IPC round trips.
     */
    @Test
    fun `the canonical-addresses table is read once for the whole list`() =
        runTest {
            provider.conversations =
                (1L..5L).map { conversationRow(threadId = it, date = it) + (RECIPIENT_IDS to "$it") }
            provider.canonicalAddresses = (1L..5L).associateWith { "+91987650000$it" }

            repository().observeConversations().test {
                awaitItem()

                assertThat(provider.canonicalAddressReads()).isEqualTo(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** An empty inbox has no recipient ids, so there is nothing to resolve. */
    @Test
    fun `an empty conversation list reads no addresses`() =
        runTest {
            repository().observeConversations().test {
                assertThat(awaitItem()).isEmpty()

                assertThat(provider.canonicalAddressReads()).isEqualTo(0)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            StandardTestDispatcher(testScheduler),
        )

    private fun contentResolver() = ApplicationProvider.getApplicationContext<Context>().contentResolver

    /**
     * The rows are maps, so a test that cares about one more column adds it --
     * `messageRow(...) + (SUBSCRIPTION_ID to 2)` -- rather than the builder
     * growing a parameter for every column in the provider.
     */
    private fun messageRow(
        threadId: Long,
        body: String? = "hi",
        address: String? = "AX-HDFCBK-T",
        type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to address,
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to 1_000L,
        Telephony.Sms.TYPE to type,
        Telephony.Sms.READ to 0,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun conversationRow(
        threadId: Long,
        date: Long,
        snippet: String = "snippet",
        messageCount: Int = 1,
        read: Int = 1,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to threadId,
        Telephony.ThreadsColumns.DATE to date,
        Telephony.ThreadsColumns.SNIPPET to snippet,
        Telephony.ThreadsColumns.MESSAGE_COUNT to messageCount,
        Telephony.ThreadsColumns.READ to read,
        Telephony.ThreadsColumns.RECIPIENT_IDS to "1",
    )
}
