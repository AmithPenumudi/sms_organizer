package app.smsorganizer.core.data

import android.content.Context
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
 * The second date column (`Message.sentAt`), which FR-M20 shows beside the
 * first and step 1.7a is what reads it at all.
 *
 * It is a test of its own because it is three different facts about one column
 * and two of them are about absence:
 *
 * - `date` and `date_sent` are **different clocks** -- when this phone wrote the
 *   row, and when the sender's network says it was sent -- and a details screen
 *   that showed one for the other would be wrong in a way nobody could see
 *   (docs/04 §2);
 * - the column is often **not there**, as a null or as 0, and 0 read as a time
 *   is 1 January 1970, which is the blank TC-DET-01 exists to forbid;
 * - on `content://mms` it is in **seconds** like its `date` neighbour, so read
 *   raw it dates a message to roughly the year 58,000.
 *
 * Through a real `ContentResolver` and real cursors, with
 * [FakeTelephonyProvider] standing in for the provider, because the unit and
 * the null handling are the whole subject. Every address and body is synthetic
 * (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositorySentAtTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `an SMS carries both of its times, each from its own column`() =
        runTest {
            provider.messages = listOf(smsRow(date = RECEIVED_MS, dateSent = SENT_MS))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                // Two assertions and not one, because the mistake worth
                // catching is the swap: either column alone reads as a
                // plausible time, and the pair is the only thing that says
                // which is which.
                assertThat(message.timestamp).isEqualTo(RECEIVED_MS)
                assertThat(message.sentAt).isEqualTo(SENT_MS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an SMS whose date_sent column is null has no sent time`() =
        runTest {
            // The column absent from the row entirely, which is what a carrier
            // that sends no timestamp leaves behind.
            provider.messages = listOf(smsRow(date = RECEIVED_MS, dateSent = null))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().sentAt).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The 1970 case, and the reason `sentAt` is nullable. `Cursor.getLong` on a
     * null column returns 0, and the platform writes a literal 0 as well, so
     * anything that does not fold 0 in with null shows "1 January 1970" as the
     * moment somebody sent a message (TC-DET-01).
     */
    @Test
    fun `an SMS whose date_sent is zero has no sent time rather than a time in 1970`() =
        runTest {
            provider.messages = listOf(smsRow(date = RECEIVED_MS, dateSent = 0L))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().sentAt).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS date_sent is in seconds and comes back in milliseconds`() =
        runTest {
            provider.mmsMessages =
                listOf(mmsRow(date = RECEIVED_MS / 1_000L, dateSent = SENT_MS / 1_000L))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                // The same multiplication `date` gets, in the same place. Read
                // raw, this would be a message sent 56,000 years from now
                // (docs/04 §2).
                assertThat(message.sentAt).isEqualTo(SENT_MS)
                assertThat(message.timestamp).isEqualTo(RECEIVED_MS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS with no date_sent has no sent time`() =
        runTest {
            provider.mmsMessages = listOf(mmsRow(date = RECEIVED_MS / 1_000L, dateSent = 0L))

            repository().observeMessages(threadId = 7).test {
                // Zero seconds would otherwise be zero milliseconds, which is
                // the same 1970 as the SMS half and not more defensible for
                // being multiplied by a thousand first.
                assertThat(awaitItem().single().sentAt).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun smsRow(
        date: Long,
        dateSent: Long?,
    ) = buildMap<String, Any?> {
        put(Telephony.Sms._ID, 1L)
        put(Telephony.Sms.THREAD_ID, 7L)
        put(Telephony.Sms.ADDRESS, "+919876500000")
        put(Telephony.Sms.BODY, "See you at 7")
        put(Telephony.Sms.DATE, date)
        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
        put(Telephony.Sms.READ, 0)
        put(Telephony.Sms.SUBSCRIPTION_ID, Message.UNKNOWN_SUBSCRIPTION)
        dateSent?.let { put(Telephony.Sms.DATE_SENT, it) }
    }

    private fun mmsRow(
        date: Long,
        dateSent: Long,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to 1L,
        Telephony.Mms.THREAD_ID to 7L,
        Telephony.Mms.DATE to date,
        Telephony.Mms.DATE_SENT to dateSent,
        Telephony.Mms.MESSAGE_BOX to MMS_INBOX,
        Telephony.Mms.READ to 0,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private companion object {
        /** `msg_box` 1 is the inbox, and is not the SMS `type` column (docs/04 §2). */
        const val MMS_INBOX = 1

        /** 5 December 2026, 12:15:00 UTC, and ninety seconds before it. */
        const val RECEIVED_MS = 1_796_472_900_000L
        const val SENT_MS = 1_796_472_810_000L
    }
}
