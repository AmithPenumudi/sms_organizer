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
 * TC-READ-14 (step 2.8l, ADR-0038): **a provider placeholder is not an address.**
 *
 * Seen on the owner's phone, 2026-12-16: a thread listed under the literal heading `'UNKNOWN_SENDER!'`
 * (single quotes and exclamation mark included), while opening it said "Unknown sender". The inbox names a
 * thread from the `canonical-addresses` table; the conversation screen names it from its messages' addresses.
 * The platform wrote its own placeholder into the first, so the two disagreed and a provider artifact reached
 * the screen as a name.
 *
 * The data layer is where the placeholder stops, so that "no address" means the same thing to every screen.
 * Every other address in these tests is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyPlaceholderAddressTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `a recipient the provider calls UNKNOWN_SENDER has no address`() =
        runTest {
            provider.conversations = listOf(thread(7, recipients = "1"))
            provider.canonicalAddresses = mapOf(1L to PLACEHOLDER)

            assertThat(inbox().single { it.threadId == 7L }.addresses).isEmpty()
        }

    @Test
    fun `a placeholder in a group drops only the placeholder`() =
        runTest {
            provider.conversations = listOf(thread(7, recipients = "1 2"))
            provider.canonicalAddresses = mapOf(1L to PLACEHOLDER, 2L to "+919876500000")

            assertThat(inbox().single { it.threadId == 7L }.addresses).containsExactly("+919876500000")
        }

    @Test
    fun `an ordinary address is untouched`() =
        runTest {
            provider.conversations = listOf(thread(7, recipients = "2"))
            provider.canonicalAddresses = mapOf(2L to "AX-HDFCBK-T")

            assertThat(inbox().single { it.threadId == 7L }.addresses).containsExactly("AX-HDFCBK-T")
        }

    @Test
    fun `an address that only resembles the placeholder is kept`() =
        runTest {
            provider.conversations = listOf(thread(7, recipients = "2"))
            provider.canonicalAddresses = mapOf(2L to "AX-UNKNOWN-T")

            assertThat(inbox().single { it.threadId == 7L }.addresses).containsExactly("AX-UNKNOWN-T")
        }

    private suspend fun TestScope.inbox(): List<Conversation> {
        var seen = emptyList<Conversation>()
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        ).observeConversations().test {
            seen = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        return seen
    }

    private fun thread(
        id: Long,
        recipients: String,
    ) = mapOf<String, Any?>(
        Telephony.ThreadsColumns._ID to id,
        Telephony.ThreadsColumns.DATE to 5_000L,
        Telephony.ThreadsColumns.SNIPPET to "snippet",
        Telephony.ThreadsColumns.MESSAGE_COUNT to 1,
        Telephony.ThreadsColumns.READ to 1,
        Telephony.ThreadsColumns.RECIPIENT_IDS to recipients,
    )

    private companion object {
        /** Exactly as the provider stores it, quotes and punctuation included. */
        const val PLACEHOLDER = "'UNKNOWN_SENDER!'"
    }
}
