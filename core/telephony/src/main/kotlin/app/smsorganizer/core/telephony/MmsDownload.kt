package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.annotation.RequiresApi
import app.smsorganizer.core.model.Message

/**
 * Asks Android to fetch a waiting MMS (step 1.5c-iii).
 *
 * The whole of the transfer belongs to the platform: it opens the carrier's
 * MMSC over the mobile network, follows the carrier's own APN configuration,
 * writes the PDU into the uri it is given and builds the acknowledgement the
 * carrier expects. None of that happens in this process, which is what lets the
 * app receive an MMS with no `INTERNET` permission (NFR-1, [MmsPduProvider]).
 *
 * So this class is small on purpose. What it adds over one call is the two
 * things that are wrong often enough to be worth naming: the manager for the
 * right SIM, and not calling at all on a device that cannot.
 */
class MmsDownload(
    private val context: Context,
) {
    /** Whether this device has an MMS stack at all. */
    fun isSupported(): Boolean = context.packageManager.hasSystemFeature(messagingFeature())

    /**
     * @param contentLocation the MMSC url out of the notification. It comes
     *   from the carrier and is handed straight back to the platform; nothing
     *   in this app parses or follows it.
     * @param destination where the platform writes the PDU -- a
     *   [MmsPduProvider] uri, which is the only kind the MmsService can open
     *   from its own process.
     *
     * A device with no MMS stack is logged and left alone rather than thrown
     * at: the caller is a broadcast receiver, and a tablet with a SIM slot and
     * no messaging feature is a device this app installs on by design (the
     * `uses-feature required="false"` in the manifest). Nothing is returned,
     * because no caller has anything to do with the answer -- the result of a
     * download arrives on [MmsDownloadedReceiver] or not at all.
     */
    fun request(
        contentLocation: String,
        destination: Uri,
        subscriptionId: Int,
        result: PendingIntent,
    ) {
        if (!isSupported()) {
            // `downloadMultimediaMessage` throws `UnsupportedOperationException`
            // here rather than failing quietly, and a receiver that throws takes
            // the receive path down with it.
            TelephonyLog.warn(TelephonyLog.RX, "no MMS stack on this device; nothing to download with")
            return
        }

        managerFor(subscriptionId).downloadMultimediaMessage(
            context,
            contentLocation,
            destination,
            // No config overrides: the carrier's own MMS configuration -- APN,
            // size limits, whether a read report is sent -- is the right one,
            // and this app has no setting that would justify contradicting it.
            null,
            result,
        )
    }

    /**
     * The same split, for the same reason, as `SmsSender.managerFor`: API 31
     * made `SmsManager` a system service and deprecated the static pair, and a
     * wrong branch is a `NoSuchMethodError` on half the phones this ships to
     * rather than a compile error. minSdk is 26 (NFR-6).
     */
    private fun managerFor(subscriptionId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            serviceManager(subscriptionId)
        } else {
            legacyManager(subscriptionId)
        }

    /**
     * -1 must not reach `createForSubscriptionId`, which answers with a manager
     * bound to a subscription that does not exist. Every message on a single-SIM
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

    @Suppress("DEPRECATION")
    private fun legacyManager(subscriptionId: Int): SmsManager =
        if (subscriptionId == Message.UNKNOWN_SUBSCRIPTION) {
            SmsManager.getDefault()
        } else {
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        }

    /**
     * Which feature says this device can fetch an MMS -- an API-level split,
     * and one `lint` had to point out.
     *
     * `FEATURE_TELEPHONY_MESSAGING` is what `downloadMultimediaMessage`
     * documents as its requirement, and it is **API 33**: Android split the
     * single telephony feature into parts so a device could have a radio
     * without an MMS stack. Below that the name does not exist on the device,
     * so `hasSystemFeature` answers *false* for it on every Android 8 to 12
     * phone -- and a guard written with it alone would refuse to download a
     * single MMS on any of them, silently, which is the whole feature gone on
     * the older half of the supported range (NFR-6, minSdk 26).
     *
     * So below 33 the question is the one that could be asked then: has this
     * device telephony at all.
     */
    private fun messagingFeature(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageManager.FEATURE_TELEPHONY_MESSAGING
        } else {
            PackageManager.FEATURE_TELEPHONY
        }
}
