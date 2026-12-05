package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import androidx.annotation.RequiresApi
import app.smsorganizer.core.domain.SmsGateway
import app.smsorganizer.core.model.Message

/**
 * [SmsGateway] over `SmsManager` (`02-architecture.md` §4.2, docs/02 §3.2).
 *
 * Three jobs, none of which the layers above should know about: find the
 * `SmsManager` for the SIM the user chose, ask Android how the body divides into
 * parts, and send every part with its own pair of status `PendingIntent`s.
 *
 * **Android divides the message, not us.** A part is 160 characters only for
 * GSM 7-bit; one character outside that alphabet switches the whole message to
 * UCS-2 and the limit drops to 70, and whether a given character is in the
 * alphabet depends on the carrier's translation tables. `divideMessage` is the
 * only thing on the device that knows, and it knows per subscription, which is
 * why it is asked *after* the manager is chosen.
 *
 * @param sentIntent builds the "this part reached the network" intent for one
 *   part of one message. Injected rather than built here because the receiver
 *   that answers it, and the request-code scheme that keeps one part's result
 *   from overwriting another's, are step 1.4c -- and because `core:telephony`
 *   cannot name a component in `:app` (docs/03 §1). The same bargain
 *   `SystemNotifier` makes with `conversationIntent`.
 * @param deliveredIntent the same, for the delivery report. Always asked for in
 *   this step; making it a user preference needs a settings store, which is 1.8.
 */
class SmsSender(
    private val context: Context,
    private val sentIntent: (messageId: Long, partIndex: Int) -> PendingIntent,
    private val deliveredIntent: (messageId: Long, partIndex: Int) -> PendingIntent,
) : SmsGateway {
    override fun send(message: Message) {
        val manager = managerFor(message.subscriptionId)
        val parts = manager.divideMessage(message.body)

        // One call whatever the part count: Android forwards a single-part list
        // to `sendTextMessage` itself, so branching here would only add a path
        // to get wrong.
        manager.sendMultipartTextMessage(
            message.address,
            // No SMSC of our own: the one the SIM is provisioned with is right,
            // and a wrong one silently stops every message from going out.
            null,
            parts,
            ArrayList(parts.indices.map { part -> sentIntent(message.id, part) }),
            ArrayList(parts.indices.map { part -> deliveredIntent(message.id, part) }),
        )
    }

    /**
     * The `SmsManager` bound to one subscription, or the platform's default when
     * no SIM was chosen -- on both sides of an API-level split.
     *
     * Android 12 registered `SmsManager` as a system service and added
     * `createForSubscriptionId`; before that the only way in was the static
     * `getDefault` / `getSmsManagerForSubscriptionId` pair, now deprecated. We
     * support both (NFR-6: minSdk 26), so both are here, and
     * `SmsSenderTest` runs on both ends of that range -- a wrong branch does not
     * fail to compile, it throws `NoSuchMethodError` on half the phones we ship
     * to. Lint caught exactly that during 1.4b.
     */
    private fun managerFor(subscriptionId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            serviceManager(subscriptionId)
        } else {
            legacyManager(subscriptionId)
        }

    /**
     * [Message.UNKNOWN_SUBSCRIPTION] must not be handed to
     * `createForSubscriptionId`: -1 is not a subscription, and asking for it
     * returns a manager bound to one that does not exist -- which then refuses
     * to send -- rather than one that falls back. Every message on a single-SIM
     * phone carries -1 (docs/04 §2), so this is the common path.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun serviceManager(subscriptionId: Int): SmsManager {
        val default = context.getSystemService(SmsManager::class.java)
        return if (subscriptionId == Message.UNKNOWN_SUBSCRIPTION) {
            default
        } else {
            default.createForSubscriptionId(subscriptionId)
        }
    }

    /**
     * Deprecated since API 31 and still the only way in below it. Nothing
     * reaches here on a newer phone.
     */
    @Suppress("DEPRECATION")
    private fun legacyManager(subscriptionId: Int): SmsManager =
        if (subscriptionId == Message.UNKNOWN_SUBSCRIPTION) {
            SmsManager.getDefault()
        } else {
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        }
}
