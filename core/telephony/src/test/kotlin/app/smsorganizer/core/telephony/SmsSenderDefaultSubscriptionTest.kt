package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * One case, in its own class because it needs [ShadowDividingSmsManager]: a
 * message with no SIM chosen must go out on the platform's default manager.
 *
 * Worth a class of its own because the wrong answer is so easy to write.
 * [Message.UNKNOWN_SUBSCRIPTION] is -1, and `createForSubscriptionId(-1)` is
 * accepted without complaint -- it hands back a manager bound to a subscription
 * that does not exist, which then refuses to send. A single-SIM phone reports
 * -1 for every message it has ever received (docs/04 §2), so this is the common
 * path, not the edge case.
 */
@RunWith(RobolectricTestRunner::class)
// Both ends of the supported range: getting hold of the default manager is an
// API-level split (NFR-6, minSdk 26), and this is the case that uses it.
@Config(sdk = [26, 36], shadows = [ShadowDividingSmsManager::class])
class SmsSenderDefaultSubscriptionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `with no SIM chosen the message goes out on the platform default`() {
        val default = platformDefault()

        sender().send(outgoing(subscriptionId = Message.UNKNOWN_SUBSCRIPTION))

        assertThat(shadowOf(default).lastSentMultipartTextMessageParams.parts)
            .containsExactly("on my way")
        // And not through a manager bound to -1, which is what asking for an
        // unknown subscription by id would have built.
        assertThat(shadowOf(boundTo(Message.UNKNOWN_SUBSCRIPTION)).lastSentMultipartTextMessageParams)
            .isNull()
    }

    /** The default manager an app on this SDK would get, split as `SmsSender` splits it. */
    private fun platformDefault(): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }

    /** The manager bound to [subscriptionId], which nothing here should have used. */
    private fun boundTo(subscriptionId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        }

    private fun sender() =
        SmsSender(
            context = context,
            sentIntent = { _, _ -> statusIntent() },
            deliveredIntent = { _, _ -> statusIntent() },
        )

    private fun statusIntent() =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent("app.smsorganizer.test.status"),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun outgoing(subscriptionId: Int) =
        Message(
            id = 42L,
            threadId = 7,
            address = "+919876543210",
            body = "on my way",
            timestamp = 1_700_000_000_000L,
            box = MessageBox.OUTBOX,
            isRead = true,
            subscriptionId = subscriptionId,
        )
}
