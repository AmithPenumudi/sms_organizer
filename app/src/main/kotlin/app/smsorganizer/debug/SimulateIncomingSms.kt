package app.smsorganizer.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.util.Log
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.telephony.SmsDeliverReceiver

/**
 * Injects an incoming SMS **through the real receiver** (step 2.8g, ADR-0035), so that an alphanumeric sender such as
 * `AX-HDFCBK-T`, which the emulator console cannot send, can be tested on an emulator.
 *
 * **DEBUG BUILDS ONLY.** This file lives in `app/src/debug` and nothing in `main`, `benchmark` or any other module may
 * name it
 * (`DebugOnlyBoundaryTest`); the built benchmark APK is checked for [TAG] and for the class by `tools/check-no-debug-
 * tools.py`,
 * run by the build after `assembleBenchmark`. **No component of any kind is declared for it**: it is an object that an
 * instrumented test calls in-process, so there is nothing for another app, or the shell, to reach (docs/07 §5: the
 * shell
 * cannot reach a non-exported component, and an exported one would let any app on the phone write into the owner's
 * inbox).
 *
 * **What it is the real path for:** it calls `SmsDeliverReceiver.onReceive` with the intent a radio-driven
 * `SMS_DELIVER`
 * carries (action, `pdus`, `format`, subscription), so PDU parsing (`Telephony.Sms.Intents.getMessagesFromIntent`), SIM
 * attribution and everything from `processIncomingSms` on are the code a real message runs. [receiver] is
 * `SmsDeliverReceiver`
 * itself, and a test asserts it is the class the manifest registers for `SMS_DELIVER`, so this cannot become a parallel
 * path.
 *
 * **What it is not, said plainly:** it is not the radio, not the OS choosing this app as the `SMS_DELIVER` target, and
 * not the
 * `BROADCAST_SMS` permission check. **`goAsync()` returns null outside a real broadcast, so the receiver runs its null
 * branch
 * here, the path no real message takes: the `goAsync` lifecycle (work finishing inside the budget, `finish()` always
 * called)
 * is NOT covered, and stays device-row material (TC-RX-02/03).** The PDU is built here (`SmsDeliverPdu`) and so makes
 * only the
 * shapes its author thought of. `receivedAt` is not settable: the receiver stamps it from the phone's own clock, and
 * setting it
 * would test a path no real message takes. **MMS is not simulated.**
 *
 * Nothing is logged but counts: never a sender or a body (CLAUDE.md).
 */
object SimulateIncomingSms {
    /**
     * The marker string that must never appear in a build that is not a debug build. It survives R8 renaming, a class
     * name does not.
     */
    const val TAG = "SmsOrg/SimulateIncoming"

    /** The class a real `SMS_DELIVER` is delivered to, which is the one this calls. */
    val receiver: Class<out BroadcastReceiver> = SmsDeliverReceiver::class.java

    /**
     * The intent a radio-driven `SMS_DELIVER` carries for one message: every part's PDU in one broadcast, in order.
     *
     * @param sender digits with an optional `+`, or an alphanumeric header of at most 11 characters.
     * @param sentAt the service-centre timestamp in the PDU (`sentAt` of the stored message), to the second.
     * @param subscriptionId the SIM, or [Message.UNKNOWN_SUBSCRIPTION] for none (what a single-SIM phone sends).
     */
    internal fun intent(
        sender: String,
        body: String,
        sentAt: Long = System.currentTimeMillis(),
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ): Intent {
        val message = SmsDeliverPdu.build(sender, body, sentAt)
        Log.i(TAG, "built one message, ${message.parts.size} part(s)")
        return Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
            .putExtra("pdus", message.parts.map { it as Any }.toTypedArray())
            .putExtra("format", "3gpp")
            .also { intent ->
                if (subscriptionId != Message.UNKNOWN_SUBSCRIPTION) {
                    intent.putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, subscriptionId)
                }
            }
    }

    /**
     * Delivers one message to [receiver], in this process. Returns once `onReceive` has returned; the work it starts is
     * asynchronous.
     */
    fun deliver(
        context: Context,
        sender: String,
        body: String,
        sentAt: Long = System.currentTimeMillis(),
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ) {
        val intent = intent(sender, body, sentAt, subscriptionId)
        receiver.getDeclaredConstructor().newInstance().onReceive(context, intent)
    }
}
