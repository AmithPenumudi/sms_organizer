package app.smsorganizer.core.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The WAP push half of step 1.5c-iii: a notification arrives, and the platform
 * is asked to fetch what it describes.
 *
 * Nothing is stored here and nothing is classified -- the push is only a notice
 * that something is waiting at the carrier. What this covers is the hand-off:
 * which url, into which uri, on which SIM, and the pushes that must *not*
 * produce a download at all.
 *
 * Every case runs on **both ends of the supported range** (NFR-6), for the
 * reason `SmsSenderTest` gives: getting hold of an `SmsManager` is an API-level
 * split, and a wrong branch compiles and then throws `NoSuchMethodError` on
 * half the phones this ships to.
 *
 * Which SIM was asked is observable because Robolectric hands back the same
 * `SmsManager` for a given subscription every time, so the shadow of the manager
 * for subscription 2 is the one that recorded the request.
 */
@RunWith(RobolectricTestRunner::class)
// `shadows` although nothing here divides a message: see
// [ShadowDividingSmsManager]. Below API 31 the platform-default `SmsManager` is
// a singleton shared with `SmsSenderDefaultSubscriptionTest`'s sandbox, and the
// two classes have to agree about its shadow.
@Config(sdk = [26, 36], shadows = [ShadowDividingSmsManager::class])
class MmsWapPushReceiverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val receiver = MmsWapPushReceiver()

    @Before
    fun giveThePhoneAnMmsStack() {
        // Robolectric reports no system features unless asked, and
        // `downloadMultimediaMessage` throws `UnsupportedOperationException`
        // without one -- which is what the guard in `MmsDownload` is for, and
        // what `a device with no MMS stack is not asked to fetch anything`
        // covers with them left off.
        //
        // Set the way a real phone reports them: the narrow messaging feature
        // exists only from API 33 (`MmsDownload.messagingFeature`). Setting
        // both on every API level would make the two branches of that split
        // indistinguishable, and a guard that asked the API 33 question on
        // Android 8 would pass this class and refuse every download on a
        // phone.
        setMmsStack(telephony = true)

        // `SmsManager.getDefault()` is a static singleton, and what the shadow
        // recorded of an earlier test's request survives into this one: without
        // this, a test asserting that nothing was fetched passes or fails on
        // the order the class happens to run in.
        listOf(Message.UNKNOWN_SUBSCRIPTION, SECOND_SIM).forEach { subscriptionId ->
            shadowOf(managerFor(subscriptionId)).clearLastDownloadedMultimediaMessageParams()
        }
    }

    @Test
    fun `a waiting message is fetched from where the carrier said`() {
        receiver.onReceive(context, push(MmsPdu.notification(contentLocation = MMSC_URL)))

        val asked = requireNotNull(download(Message.UNKNOWN_SUBSCRIPTION))
        assertThat(asked.locationUrl).isEqualTo(MMSC_URL)
    }

    @Test
    fun `the PDU is written somewhere only this app can name`() {
        receiver.onReceive(context, push(MmsPdu.notification()))

        val destination = requireNotNull(download(Message.UNKNOWN_SUBSCRIPTION)).contentUri
        // A content:// uri and not a file path, because the process that writes
        // it is not this one (docs/04 §2, MmsPduProvider).
        assertThat(destination.scheme).isEqualTo("content")
        assertThat(destination.authority).isEqualTo(MmsPduProvider.authority(context))
        assertThat(destination.lastPathSegment).matches("[0-9a-f]{32}")
    }

    @Test
    fun `the message is fetched on the SIM the push arrived on`() {
        receiver.onReceive(
            context,
            push(MmsPdu.notification()).putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SECOND_SIM),
        )

        // An MMS is fetched over one SIM's data connection and belongs to that
        // SIM's conversation. Asking the default manager would put a message
        // that arrived on SIM 2 on SIM 1's bill.
        assertThat(download(SECOND_SIM)).isNotNull()
        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `a push carrying the pre-standard subscription key is not lost`() {
        // Some OEM builds still use the key `SubscriptionManager` replaced, and
        // reading only the documented one attributes the message to no SIM.
        receiver.onReceive(context, push(MmsPdu.notification()).putExtra("subscription", SECOND_SIM))

        assertThat(download(SECOND_SIM)).isNotNull()
    }

    @Test
    fun `two pushes arriving together are two separate downloads`() {
        receiver.onReceive(context, push(MmsPdu.notification(contentLocation = MMSC_URL)))
        val first = requireNotNull(download(Message.UNKNOWN_SUBSCRIPTION)).contentUri

        receiver.onReceive(context, push(MmsPdu.notification(contentLocation = "$MMSC_URL&second")))
        val second = requireNotNull(download(Message.UNKNOWN_SUBSCRIPTION)).contentUri

        // Two MMS seconds apart is ordinary. One destination for both, and the
        // second download overwrites the first before anything has read it.
        assertThat(second).isNotEqualTo(first)
    }

    @Test
    fun `a malformed push is dropped rather than fetched`() {
        // A broadcast receiver that throws takes the receive path down, and the
        // codec answers null for a PDU it cannot read (step 1.5c-i).
        receiver.onReceive(context, push(byteArrayOf(0x00, 0x01, 0x02)))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `a push with no PDU on it is dropped rather than fetched`() {
        receiver.onReceive(context, Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `a notification with nowhere to fetch from is dropped`() {
        // The content location is the only thing a notification is for, and the
        // codec refuses one that lacks it. Fetching "" would spend a round trip
        // to be told so.
        receiver.onReceive(context, push(MmsPdu.notification(contentLocation = null)))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `a carrier pushing its own content costs the user no data`() {
        // The spec's "auto" class is machine traffic, which a phone is not meant
        // to show the user -- so downloading it would spend mobile data on
        // something that is then thrown away.
        receiver.onReceive(context, push(MmsPdu.notification(messageClass = MmsNotification.CLASS_AUTO)))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `an advertisement is still the user's message`() {
        // Only "auto" is dropped. An advertisement is a message somebody chose
        // to send, and which tab it lands in is the classifier's decision
        // (docs/05), not this receiver's.
        receiver.onReceive(context, push(MmsPdu.notification(messageClass = MmsNotification.CLASS_ADVERTISEMENT)))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNotNull()
    }

    @Test
    fun `a device with no MMS stack is not asked to fetch anything`() {
        // A tablet with a SIM slot and no messaging feature is a device this app
        // installs on by design (`uses-feature required="false"`), and the
        // platform call throws rather than failing quietly -- which in a
        // broadcast receiver takes the receive path down.
        setMmsStack(telephony = false, messaging = false)

        receiver.onReceive(context, push(MmsPdu.notification()))

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `the platform is told where to report, and about which PDU`() {
        receiver.onReceive(context, push(MmsPdu.notification()))

        val asked = requireNotNull(download(Message.UNKNOWN_SUBSCRIPTION))
        // Without a result intent the message is fetched and nobody is told:
        // the PDU sits in the cache and no row is ever written.
        val reported = shadowOf(requireNotNull(asked.downloadedIntent)).savedIntent
        assertThat(reported.action).isEqualTo(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED)
        // The same token on both sides. Two tokens and the receiver reads a
        // file nothing ever wrote, on a download the user has already paid for.
        assertThat(reported.data?.lastPathSegment).isEqualTo(asked.contentUri.lastPathSegment)
    }

    @Test
    fun `a device with a radio and no messaging stack is asked only where the question exists`() {
        // A cellular tablet with data and no SMS is what Android split the
        // telephony feature up for in API 33.
        setMmsStack(telephony = true, messaging = false)

        receiver.onReceive(context, push(MmsPdu.notification()))

        // The assertion changes with the API level, because the question does:
        // from 33 the narrow feature is the right one to ask and the answer is
        // no. Below it the name does not exist on the device, so the only
        // question available is whether there is a radio at all -- which is
        // what the split costs, and why it is written down here.
        val asked = download(Message.UNKNOWN_SUBSCRIPTION) != null
        assertThat(asked).isEqualTo(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
    }

    @Test
    fun `another app's broadcast is not ours to act on`() {
        val wrongAction =
            Intent("android.provider.Telephony.SMS_DELIVER").putExtra("data", MmsPdu.notification())

        receiver.onReceive(context, wrongAction)

        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    /**
     * What this phone reports about its telephony, with the default being what
     * a real one of that API level says: `FEATURE_TELEPHONY_MESSAGING` is API
     * 33, so a device below it has never heard the name and answers false --
     * which is the whole reason `MmsDownload.messagingFeature` splits.
     */
    private fun setMmsStack(
        telephony: Boolean,
        messaging: Boolean = telephony && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
    ) {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, telephony)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY_MESSAGING, messaging)
    }

    private fun push(pdu: ByteArray): Intent =
        Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION)
            .setType("application/vnd.wap.mms-message")
            // `data` is where the platform puts the notification-ind's bytes.
            .putExtra("data", pdu)

    /** What was asked of the `SmsManager` for one subscription, or null. */
    private fun download(subscriptionId: Int): Download? {
        val params = shadowOf(managerFor(subscriptionId)).lastDownloadedMultimediaMessageParams ?: return null
        return Download(params.locationUrl, params.contentUri, params.downloadedIntent)
    }

    private data class Download(
        val locationUrl: String,
        val contentUri: Uri,
        /** Null is a case of its own: the platform was asked to fetch and told nobody. */
        val downloadedIntent: PendingIntent?,
    )

    /**
     * The same two ways in as `MmsDownload.managerFor`, because the shadow that
     * records a request belongs to the *instance* the code used: read the
     * legacy static on API 36 and the request is on the service manager, where
     * this is not looking, and the test passes a positive case as a negative
     * one.
     */
    private fun managerFor(subscriptionId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val default = context.getSystemService(SmsManager::class.java)
            if (subscriptionId == Message.UNKNOWN_SUBSCRIPTION) {
                default
            } else {
                default.createForSubscriptionId(subscriptionId)
            }
        } else {
            @Suppress("DEPRECATION")
            if (subscriptionId == Message.UNKNOWN_SUBSCRIPTION) {
                SmsManager.getDefault()
            } else {
                SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            }
        }

    private companion object {
        const val MMSC_URL = "http://mmsc.example.in/fetch?id=5Cprdz"
        const val SECOND_SIM = 2
    }
}
