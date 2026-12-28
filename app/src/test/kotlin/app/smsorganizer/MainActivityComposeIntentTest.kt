package app.smsorganizer

import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.telephony.ComposeRequest
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-TX-05 (docs/07 §3.8): which intents open the composer pre-filled, and
 * which ones must not.
 *
 * The decision is a companion function rather than something inside `onCreate`
 * for exactly this reason -- the activity cannot be asked what it would do with
 * an intent without being started, and the thing most likely to be wrong is
 * which actions are let through, not what the screen then draws.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityComposeIntentTest {
    @Test
    fun `a sendto opens the composer with both boxes filled`() {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:9876543210?body=hi"))

        assertThat(MainActivity.composeToOpen(intent))
            .isEqualTo(ComposeRequest(address = "9876543210", body = "hi"))
    }

    @Test
    fun `TC-LOCK-07 - the unlock notice's tap fills the composer with the words that were not sent`() {
        val words = "a & b?\nsecond line"
        val intent = MainActivity.composeIntent(ApplicationProvider.getApplicationContext(), "+919876500000", words)

        assertThat(MainActivity.composeToOpen(intent))
            .isEqualTo(ComposeRequest(address = "+919876500000", body = words))
        assertThat(intent.component?.className).isEqualTo(MainActivity::class.java.name)
    }

    @Test
    fun `shared text opens the composer with nobody to send it to yet`() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "look at this")

        assertThat(MainActivity.composeToOpen(intent))
            .isEqualTo(ComposeRequest(address = "", body = "look at this"))
    }

    @Test
    fun `an ordinary launch opens no composer`() {
        assertNull(MainActivity.composeToOpen(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun `no intent at all opens no composer`() {
        assertNull(MainActivity.composeToOpen(null))
    }

    /**
     * A notification tap is an explicit intent with a thread id on it and no
     * action of ours. It must open the thread, not a composer -- the two
     * requests travel on the same activity.
     */
    @Test
    fun `a notification tap opens a thread, not a composer`() {
        val intent = Intent().putExtra("app.smsorganizer.extra.THREAD_ID", 7L)

        assertNull(MainActivity.composeToOpen(intent))
        assertThat(MainActivity.threadToOpen(intent)).isEqualTo(7L)
    }

    /**
     * The service handles the call screen's quick reply with no UI (FR-M9). If
     * this activity also claimed it, Android would have two components offering
     * to answer one intent and the user would be asked to choose -- on the
     * incoming-call screen.
     */
    @Test
    fun `a quick reply from the call screen is not the activity's to open`() {
        val intent =
            Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:123"))
                .putExtra(Intent.EXTRA_TEXT, "can't talk")

        assertNull(MainActivity.composeToOpen(intent))
    }

    @Test
    fun `a sendto that names nobody and says nothing opens no composer`() {
        assertNull(MainActivity.composeToOpen(Intent(Intent.ACTION_SENDTO)))
    }
}
