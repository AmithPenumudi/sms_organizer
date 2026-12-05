package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SendOutcome
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The `SmsManager` wrapper of step 1.4b: divide, send every part, and attach the
 * status `PendingIntent`s the receiver in 1.4c will answer on
 * (`02-architecture.md` §4.2). TC-TX-03, and the unit half of TC-TX-04.
 *
 * It asks Android to divide the body rather than counting characters here, which
 * is the point: 160 is only the limit for GSM 7-bit, and an Indic script drops it
 * to 70 per part. `divideMessage` knows the encoding the subscription will
 * actually use, and this test asserts against what it returned rather than
 * against a number of its own.
 *
 * Which SIM was used is observable because Robolectric hands back the same
 * `SmsManager` for a given subscription every time, so the shadow of the manager
 * for subscription 2 is the one that recorded the send.
 *
 * Every case runs on **both ends of the supported range**, because getting hold
 * of an `SmsManager` is an API-level split: Android 12 registered it as a system
 * service and added `createForSubscriptionId`, and below that the only way in is
 * the deprecated static pair. A wrong branch compiles fine and throws
 * `NoSuchMethodError` on half the phones we ship to, which is the same reason
 * `PlatformDefaultSmsAppRepositoryTest` names the API in every case.
 */
@RunWith(RobolectricTestRunner::class)
// NFR-6: the oldest release the app supports, and the one it targets.
@Config(sdk = [26, 36])
class SmsSenderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** (messageId, partIndex) the sender asked a sent intent for, in order. */
    private val sentAsked = mutableListOf<Pair<Long, Int>>()

    /** The same for delivery intents. */
    private val deliveredAsked = mutableListOf<Pair<Long, Int>>()

    @Test
    fun `a short message goes out as one part, on the SIM that was chosen`() {
        sender().send(outgoing(body = "on my way", subscriptionId = CHOSEN_SIM))

        val params = shadowOf(managerFor(CHOSEN_SIM)).lastSentMultipartTextMessageParams
        assertThat(params.destinationAddress).isEqualTo("+919876543210")
        assertThat(params.parts).containsExactly("on my way")
        // Null, so the carrier's own SMSC is used rather than one we invented.
        assertThat(params.scAddress).isNull()
        assertThat(params.sentIntents).hasSize(1)
        assertThat(params.deliveryIntents).hasSize(1)
    }

    @Test
    fun `a long message is divided by the platform, not sent whole`() {
        // Longer than one GSM 7-bit part, so Android has to split it.
        val long = "a".repeat(200)

        sender().send(outgoing(body = long, subscriptionId = CHOSEN_SIM))

        val params = shadowOf(managerFor(CHOSEN_SIM)).lastSentMultipartTextMessageParams
        assertThat(params.parts).hasSize(2)
        assertThat(params.parts.joinToString(separator = "")).isEqualTo(long)
    }

    @Test
    fun `every part gets its own sent and delivered intent, in part order`() {
        sender().send(outgoing(body = "a".repeat(200), subscriptionId = CHOSEN_SIM))

        val params = shadowOf(managerFor(CHOSEN_SIM)).lastSentMultipartTextMessageParams
        // One of each per part. A short list would leave later parts with no
        // report at all, and the row would never leave "sending".
        assertThat(params.sentIntents).hasSize(params.parts.size)
        assertThat(params.deliveryIntents).hasSize(params.parts.size)
        // Asked for by part index, so 1.4c can derive a request code that does
        // not collide with another part's or another message's.
        assertThat(sentAsked).containsExactly(MESSAGE_ID to 0, MESSAGE_ID to 1).inOrder()
        assertThat(deliveredAsked).containsExactly(MESSAGE_ID to 0, MESSAGE_ID to 1).inOrder()
        // In order, not reversed: part 1's report must not be written as part 0's.
        assertThat(params.sentIntents).containsExactly(sentIntent(0), sentIntent(1)).inOrder()
        assertThat(params.deliveryIntents).containsExactly(deliveredIntent(0), deliveredIntent(1)).inOrder()
    }

    @Test
    fun `a body with no parts asks for no status intents at all`() {
        sender().send(outgoing(body = "", subscriptionId = CHOSEN_SIM))

        // Android divides an empty body into zero parts, so there is nothing to
        // send and -- the part that bites -- no part for a report to arrive
        // about. The row would sit on "sending" for ever. That is why the guard
        // in `SendMessage` is load-bearing rather than belt-and-braces.
        val params = shadowOf(managerFor(CHOSEN_SIM)).lastSentMultipartTextMessageParams
        assertThat(params.parts).isEmpty()
        assertThat(sentAsked).isEmpty()
        assertThat(deliveredAsked).isEmpty()
    }

    @Test
    fun `the generic failure code is the platform's own`() {
        // `core:model` is a pure JVM module and cannot see `android.telephony`
        // (docs/03 §1), so it carries its own copy of this code. This is the
        // assertion that keeps the copy honest.
        assertThat(SendOutcome.Failed.GENERIC_FAILURE).isEqualTo(SmsManager.RESULT_ERROR_GENERIC_FAILURE)
    }

    private fun sender() =
        SmsSender(
            context = context,
            sentIntent = { messageId, part ->
                sentAsked += messageId to part
                sentIntent(part)
            },
            deliveredIntent = { messageId, part ->
                deliveredAsked += messageId to part
                deliveredIntent(part)
            },
        )

    private fun sentIntent(part: Int) = statusIntent("sent", part)

    private fun deliveredIntent(part: Int) = statusIntent("delivered", part)

    /**
     * A real `PendingIntent`, distinct per part and per kind, so that asserting
     * on the lists handed to `SmsManager` says something about their order.
     * 1.4c replaces this with the scheme docs/02 §4.2 describes.
     */
    private fun statusIntent(
        kind: String,
        part: Int,
    ) = PendingIntent.getBroadcast(
        context,
        part,
        Intent("app.smsorganizer.test.$kind"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * The manager an app on this SDK would get for [subscriptionId] -- the same
     * split `SmsSender` makes, so that moving its branch in either direction
     * leaves the test looking at an instance that recorded nothing.
     */
    private fun managerFor(subscriptionId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        }

    private fun outgoing(
        body: String,
        subscriptionId: Int,
    ) = Message(
        id = MESSAGE_ID,
        threadId = 7,
        address = "+919876543210",
        body = body,
        timestamp = 1_700_000_000_000L,
        box = MessageBox.OUTBOX,
        isRead = true,
        subscriptionId = subscriptionId,
    )

    private companion object {
        const val MESSAGE_ID = 42L

        /** Not 0 or 1: a value the platform would not have picked by default. */
        const val CHOSEN_SIM = 2
    }
}
