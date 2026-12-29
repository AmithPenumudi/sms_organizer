package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * TC-UC-06 (step 2.12): `SendMessage` with the real [SmsSender] behind it. One long message is **one** row holding the
 * whole text, handed to the radio as three parts. Neither half's own tests can see a row written per part.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36])
class SendLongMessageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val messages = FakeMessageRepository()

    @Test
    fun `TC-UC-06 - a 400-character body is inserted once and sent in three parts`() =
        runTest {
            // Not one letter repeated, so parts that are duplicated or out of order do not join back into the body.
            val body = (1..200).joinToString("") { it.toString() }.take(400)
            val status = { _: Long, part: Int -> statusIntent(part) }
            val sender = SmsSender(context, status, status)
            val send = SendMessage(messages, sender, RecipientGuard { true }, now = { 1L })

            send("+919876543210", body, subscriptionId = SIM)

            assertThat(messages.sent.single().body).isEqualTo(body)
            val parts = shadowOf(manager()).lastSentMultipartTextMessageParams.parts
            assertThat(parts).hasSize(3)
            assertThat(parts.joinToString("")).isEqualTo(body)
        }

    private fun statusIntent(part: Int) =
        PendingIntent.getBroadcast(context, part, Intent("app.smsorganizer.test"), PendingIntent.FLAG_IMMUTABLE)

    private fun manager(): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(SIM)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getSmsManagerForSubscriptionId(SIM)
        }

    private companion object {
        /** A named SIM, as in `SmsSenderTest`: Robolectric on API 26 has no default to send on. */
        const val SIM = 2
    }
}
