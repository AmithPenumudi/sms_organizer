package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The `PendingIntent`s `SmsSender` attaches to a send, and the one place that
 * knows how they are told apart (`02-architecture.md` §4.2).
 *
 * Run on API 26 and 36 because the mutability of the delivery report's
 * `PendingIntent` is spelled differently on either side of Android 12: there is
 * a flag for it from API 31, and below that it is the default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36])
class SmsStatusIntentsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun dataOf(pending: PendingIntent) = shadowOf(pending).savedIntent.data.toString()

    @Test
    fun `each part of a message reports through its own intent`() {
        val first = SmsStatusReceiver.sentIntent(context, messageId = 42L, partIndex = 0)
        val second = SmsStatusReceiver.sentIntent(context, messageId = 42L, partIndex = 1)

        // In the data, not only in an extra: `PendingIntent` decides whether two
        // intents are the same without looking at extras, so two parts that
        // differed only in an extra would share one `PendingIntent` and part 1's
        // result would be recorded as part 0's.
        assertThat(dataOf(first)).isEqualTo("smsorganizer://send-status/sent/42/0")
        assertThat(dataOf(second)).isEqualTo("smsorganizer://send-status/sent/42/1")
        assertThat(shadowOf(first).requestCode).isNotEqualTo(shadowOf(second).requestCode)
    }

    @Test
    fun `two messages do not share one report intent`() {
        val first = SmsStatusReceiver.sentIntent(context, messageId = 42L, partIndex = 0)
        val second = SmsStatusReceiver.sentIntent(context, messageId = 43L, partIndex = 0)

        assertThat(dataOf(first)).isNotEqualTo(dataOf(second))
        assertThat(shadowOf(first).requestCode).isNotEqualTo(shadowOf(second).requestCode)
    }

    @Test
    fun `the two halves of one part's answer arrive separately`() {
        val sent = SmsStatusReceiver.sentIntent(context, messageId = 42L, partIndex = 0)
        val delivered = SmsStatusReceiver.deliveredIntent(context, messageId = 42L, partIndex = 0)

        // One `PendingIntent` for both would have the delivery report overwrite
        // the sent result, or the other way round, on the same part.
        assertThat(dataOf(delivered)).isEqualTo("smsorganizer://send-status/delivered/42/0")
        assertThat(shadowOf(sent).requestCode).isNotEqualTo(shadowOf(delivered).requestCode)
    }

    @Test
    fun `a report intent is explicit, so nothing else can answer for the radio`() {
        val intent = shadowOf(SmsStatusReceiver.sentIntent(context, 42L, 0)).savedIntent

        assertThat(intent.component?.className).isEqualTo(SmsStatusReceiver::class.java.name)
        assertThat(intent.action).isEqualTo(SmsStatusReceiver.ACTION_SEND_STATUS)
    }

    @Test
    fun `the sent intent is immutable, because the answer is not in the intent`() {
        val flags = shadowOf(SmsStatusReceiver.sentIntent(context, 42L, 0)).flags

        assertThat(flags and PendingIntent.FLAG_IMMUTABLE).isNotEqualTo(0)
    }

    @Test
    fun `the delivered intent can take the status report the platform fills in`() {
        val flags = shadowOf(SmsStatusReceiver.deliveredIntent(context, 42L, 0)).flags

        // ADR-0008. The delivered-or-not answer is a raw PDU the platform adds as
        // an extra, and a fill-in on an immutable `PendingIntent` is ignored --
        // so an immutable one turns every delivery report into "it arrived",
        // including the ones saying it never did.
        assertThat(flags and PendingIntent.FLAG_IMMUTABLE).isEqualTo(0)
    }
}
