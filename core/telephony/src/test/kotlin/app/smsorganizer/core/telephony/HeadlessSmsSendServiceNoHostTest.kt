package app.smsorganizer.core.telephony

import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The service against a plain `Application` -- one that does not implement
 * [SmsSendHost].
 *
 * A class of its own because the `Application` is chosen for the whole test
 * class: `HeadlessSmsSendServiceTest` holds a typed reference to its host
 * application, so a single method there cannot swap it out.
 *
 * Worth a test rather than a comment: this is the failure docs/08 §7 records
 * for the other two components, and the one the user cannot see. Android has
 * started a process to send their reply, and if the cast threw, that process
 * would die instead -- with no UI, no notification and nothing in the thread.
 */
@RunWith(RobolectricTestRunner::class)
class HeadlessSmsSendServiceNoHostTest {
    @Test
    fun `an application that is not a host is logged and survived`() {
        val intent =
            Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:123"))
                .putExtra(Intent.EXTRA_TEXT, "ok")

        val service =
            Robolectric
                .buildService(HeadlessSmsSendService::class.java, intent)
                .create()
                .get()

        service.onStartCommand(intent, 0, START_ID)

        // Stopped, not left running: a service Android keeps alive for nothing
        // holds the whole process up with it.
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
    }

    private companion object {
        const val START_ID = 7
    }
}
