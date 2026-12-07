package app.smsorganizer.core.telephony

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * The receiver against a plain `Application` -- one that does not implement
 * [MmsReceiveHost].
 *
 * A class of its own for the reason `HeadlessSmsSendServiceNoHostTest` is: the
 * `Application` is chosen for the whole test class, and
 * `MmsDownloadedReceiverTest` holds a typed reference to its host.
 *
 * Worth a test rather than a comment. This is the failure docs/08 §7 records
 * for the other components, and the one the user cannot see: the message was
 * fetched, their mobile data was spent on it, and a cast that threw would take
 * the process down instead of leaving a line in the log.
 */
@RunWith(RobolectricTestRunner::class)
class MmsDownloadedReceiverNoHostTest {
    @Test
    fun `an application that is not a host is logged and survived`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider =
            Robolectric.setupContentProvider(MmsPduProvider::class.java, MmsPduProvider.authority(context))
        ShadowContentResolver.registerProviderInternal(MmsPduProvider.authority(context), provider)
        val token = MmsPduProvider.newToken()
        context.contentResolver.openOutputStream(MmsPduProvider.uriFor(context, token))?.use {
            it.write(MmsPdu.retrieveConf())
        }

        val result =
            runCatching {
                MmsDownloadedReceiver().onReceive(
                    context,
                    Intent(MmsDownloadedReceiver.ACTION_MMS_DOWNLOADED)
                        .setData("smsorganizer://mms-download/-1/$token".toUri())
                        .putExtra("resultCode", Activity.RESULT_OK),
                )
            }

        assertThat(result.isSuccess).isTrue()
        // The PDU is still there, because nothing read it: the receiver gave up
        // before the download was anybody's to store. 1.5d, which adds a row
        // for a message waiting to be fetched, is where that could be retried.
        assertThat(
            context.contentResolver
                .openInputStream(MmsPduProvider.uriFor(context, token))
                ?.use { it.readBytes() }
                ?.isNotEmpty(),
        ).isTrue()
    }
}
