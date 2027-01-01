package app.smsorganizer.core.telephony

import android.app.Application
import android.app.PendingIntent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MmsDownloadRequest
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The port the button on a waiting bubble reaches the platform through
 * (step 1.5d-ii).
 *
 * `MmsWapPushReceiverTest` covers this same assembly as the *push* drives it;
 * this covers it as the second caller does, which is the whole reason the
 * assembly moved out of the receiver. What would break silently is the pair of
 * tokens -- the uri the PDU is written into, and the uri the result names -- and
 * a mismatch there is a message fetched, paid for and never read.
 *
 * Both ends of the supported range (NFR-6), for the reason every download test
 * runs on both: getting hold of an `SmsManager` is an API-31 split, and a wrong
 * branch compiles and then throws `NoSuchMethodError` on half the phones this
 * ships to.
 */
@RunWith(RobolectricTestRunner::class)
// `shadows` for the reason `MmsWapPushReceiverTest` gives: below API 31 the
// platform-default `SmsManager` is a singleton shared between test classes, and
// they have to agree about its shadow.
@Config(sdk = [26, 36], shadows = [ShadowDividingSmsManager::class])
class PlatformMmsFetcherTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val fetcher by lazy { PlatformMmsFetcher(context) }

    @Before
    fun giveThePhoneAnMmsStack() {
        // `downloadMultimediaMessage` throws without a telephony feature, and
        // Robolectric reports none unless asked. Set the way a real phone of
        // this API level reports them (`MmsDownload.messagingFeature`).
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        shadowOf(context.packageManager).setSystemFeature(
            PackageManager.FEATURE_TELEPHONY_MESSAGING,
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
        )

        // What an earlier test asked of a static `SmsManager` survives into this
        // one, so a case asserting that nothing was fetched would otherwise pass
        // or fail on the order the classes happen to run in.
        listOf(Message.UNKNOWN_SUBSCRIPTION, SECOND_SIM).forEach { subscriptionId ->
            shadowOf(managerFor(subscriptionId)).clearLastDownloadedMultimediaMessageParams()
        }
    }

    @Test
    fun `the carrier's url is handed over untouched, on the row's own SIM`() {
        fetcher.fetch(request())

        // An MMS is fetched over one SIM's data connection: asking the default
        // manager would put a message that arrived on SIM 2 on SIM 1's bill.
        val asked = requireNotNull(download(SECOND_SIM))
        // Nothing here parses or rewrites a content location. It came from the
        // carrier and goes back to the carrier's own MmsService.
        assertThat(asked.locationUrl).isEqualTo(MMSC_URL)
        assertThat(download(Message.UNKNOWN_SUBSCRIPTION)).isNull()
    }

    @Test
    fun `the PDU is written where the result says it was`() {
        fetcher.fetch(request())

        val asked = requireNotNull(download(SECOND_SIM))
        val reported = shadowOf(requireNotNull(asked.downloadedIntent)).savedIntent
        assertThat(reported.action).isEqualTo(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED)
        // One token, two uris, built in one place so they cannot drift. This is
        // what "cannot drift" means: two tokens and the receiver reads a file
        // nothing ever wrote, on a download the user has already paid for.
        assertThat(reported.data?.pathSegments?.get(1)).isEqualTo(asked.contentUri.lastPathSegment)
    }

    @Test
    fun `the result names the row this attempt is for`() {
        fetcher.fetch(request())

        val reported = shadowOf(requireNotNull(download(SECOND_SIM)?.downloadedIntent)).savedIntent
        // In the data uri rather than an extra, because two `PendingIntent`s
        // differing only in their extras are one `PendingIntent` (1.5c-iii).
        // And a failed download brings back no PDU and so no transaction id, so
        // this is the only way a failure reaches the right row.
        assertThat(reported.data?.pathSegments?.last()).isEqualTo(WAITING_ROW.toString())
    }

    @Test
    fun `two attempts at the same message do not share a destination`() {
        fetcher.fetch(request())
        val first = requireNotNull(download(SECOND_SIM)).contentUri
        fetcher.fetch(request())
        val second = requireNotNull(download(SECOND_SIM)).contentUri

        // A token per attempt. Tapping "Try again" while the first answer is
        // still in flight must not land the second answer in the first's file.
        assertThat(second).isNotEqualTo(first)
    }

    @Test
    fun `the PDU goes somewhere only this app can name`() {
        fetcher.fetch(request())

        val destination = requireNotNull(download(SECOND_SIM)).contentUri
        // A content:// uri and not a file path, because the process that writes
        // it is not this one (docs/04 §2, MmsPduProvider).
        assertThat(destination.scheme).isEqualTo("content")
        assertThat(destination.authority).isEqualTo(MmsPduProvider.authority(context))
        assertThat(destination.lastPathSegment).matches("[0-9a-f]{32}")
    }

    @Test
    fun `a push with no row of its own is still fetched`() {
        fetcher.fetch(contentLocation = MMSC_URL, subscriptionId = SECOND_SIM, waitingId = null)

        val reported = shadowOf(requireNotNull(download(SECOND_SIM)?.downloadedIntent)).savedIntent
        // The receiver's other case: a push naming no sender has no conversation
        // to be threaded into and so no row, and is still worth fetching because
        // the retrieve-conf usually names its own sender (1.5d-i).
        assertThat(reported.data?.pathSegments).hasSize(2)
    }

    @Test
    fun `a device with no MMS stack is not asked to fetch anything`() {
        // A tablet with a SIM slot and no messaging feature is a device this app
        // installs on by design, and the platform call throws rather than
        // failing quietly -- which from a button press would take the screen
        // down with it.
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, false)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY_MESSAGING, false)

        fetcher.fetch(request())

        assertThat(download(SECOND_SIM)).isNull()
    }

    private fun request() =
        MmsDownloadRequest(
            messageId = WAITING_ROW,
            contentLocation = MMSC_URL,
            subscriptionId = SECOND_SIM,
            expiresAt = null,
        )

    /** TC-MMS-07: the answer a screen needs before offering a download. */
    @Test
    fun `with no telephony it says it cannot fetch`() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, false)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY_MESSAGING, false)

        assertThat(PlatformMmsFetcher(context).canFetch()).isFalse()
    }

    /** What was asked of the `SmsManager` for one subscription, or null. */
    private fun download(subscriptionId: Int): Download? {
        val params =
            shadowOf(managerFor(subscriptionId)).lastDownloadedMultimediaMessageParams ?: return null
        return Download(params.locationUrl, params.contentUri, params.downloadedIntent)
    }

    private data class Download(
        val locationUrl: String,
        val contentUri: Uri,
        /** Null is a case of its own: the platform was asked to fetch and told nobody. */
        val downloadedIntent: PendingIntent?,
    )

    /**
     * The same two ways in as `MmsDownload.managerFor`: the shadow that records
     * a request belongs to the *instance* the code used, so reading the wrong
     * one passes a positive case as a negative one.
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
        const val WAITING_ROW = 42L
    }
}
