package app.smsorganizer.core.telephony

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.RefuseComposeWhileLocked
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeSettingsRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * TC-TX-06 (docs/07 §3.8): the quick reply chosen on the incoming-call screen
 * goes out with no UI of ours appearing (FR-M9).
 *
 * A real `Service`, built and started the way Android starts it, rather than a
 * direct call to `onStartCommand`: the two things most likely to be wrong here
 * are whether the work survives the start returning and whether the service
 * ever stops itself, and neither is visible to a plain function call.
 *
 * The service reaches the graph through the `Application`, the same inversion
 * `SmsDeliverReceiver` and `SmsStatusReceiver` use, so the test supplies an
 * `Application` that is a host and the seam under test is the real one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = HeadlessSmsSendServiceTest.HostApplication::class)
class HeadlessSmsSendServiceTest {
    class HostApplication :
        Application(),
        SmsSendHost {
        override lateinit var sendMessage: SendMessage
        override lateinit var refuseComposeWhileLocked: RefuseComposeWhileLocked
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val notifier = FakeNotifier()
    private val settings = FakeSettingsRepository()
    private var deviceLocked = false

    @Test
    fun `TC-LOCK-08 - with the lock on a quick reply from a locked phone sends and stores nothing, and says so`() =
        runTest {
            settings.setAppLock(AppLockSettings(enabled = true))
            deviceLocked = true

            val service = start(respondVia("smsto:+919876500000", "Call you later"))

            assertThat(gateway.sent).isEmpty()
            assertThat(messages.sent).isEmpty()
            assertThat(notifier.unlockToSend).containsExactly("+919876500000" to "Call you later")
            assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        }

    @Test
    fun `a quick reply from the call screen is sent`() =
        runTest {
            start(respondVia("smsto:+919876500000", "Can't talk, in a meeting"))

            assertThat(gateway.sent.map { it.body }).containsExactly("Can't talk, in a meeting")
            assertThat(gateway.sent.single().address).isEqualTo("+919876500000")
        }

    /** It is in the outbox before the radio is asked, as every other send is. */
    @Test
    fun `the reply is stored, so it is in the thread whatever the radio does`() =
        runTest {
            start(respondVia("smsto:123", "on my way"))

            assertThat(messages.sent.map { it.body }).containsExactly("on my way")
            assertThat(gateway.sent.single().box).isEqualTo(MessageBox.OUTBOX)
        }

    /**
     * There is no picker on a call screen, and the intent names no subscription,
     * so the platform's own default SIM is the only honest answer. Inventing one
     * -- the first SIM, say -- would send a reply out on a SIM the user did not
     * choose, and bill them for it.
     */
    @Test
    fun `the reply goes out on the platform's default SIM`() =
        runTest {
            start(respondVia("smsto:123", "ok"))

            assertThat(gateway.sent.single().subscriptionId).isEqualTo(Message.UNKNOWN_SUBSCRIPTION)
        }

    @Test
    fun `a reply with no text is not sent`() =
        runTest {
            start(respondVia("smsto:123", "   "))

            assertThat(gateway.sent).isEmpty()
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `a reply with no recipient is not sent`() =
        runTest {
            val intent = Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE).putExtra(Intent.EXTRA_TEXT, "hello?")

            start(intent)

            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `an intent carrying nothing at all is not sent`() =
        runTest {
            start(Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE))

            assertThat(gateway.sent).isEmpty()
        }

    /**
     * `START_NOT_STICKY` means Android never restarts this service with a null
     * intent, but `onStartCommand` is declared to accept one and a crash here
     * would be in the one component whose failures the user cannot see.
     */
    @Test
    fun `no intent at all is not sent`() =
        runTest {
            start(null)

            assertThat(gateway.sent).isEmpty()
        }

    /**
     * The service holds the process up while the send runs and then lets go. Not
     * stopping would leave it running for the rest of the process's life; stopping
     * before the send had been handed to the radio would risk the work being
     * killed with nothing written.
     */
    @Test
    fun `the service stops itself once the reply has gone`() =
        runTest {
            val service = start(respondVia("smsto:123", "ok"))

            assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        }

    @Test
    fun `the service stops itself when the words turned out to be empty`() =
        runTest {
            val service = start(respondVia("smsto:123", ""))

            assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        }

    /**
     * The other way out, and a separate test because it leaves by a different
     * door: an intent with neither a recipient nor any text never reaches the
     * send at all, so the stop in the coroutine's `finally` cannot be what
     * stops it.
     */
    @Test
    fun `the service stops itself when the intent carried nothing`() =
        runTest {
            val service = start(Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE))

            assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        }

    /**
     * A refused send must not take the process down. The row is already in the
     * outbox marked failed by `SendMessage`, which is what the user sees in the
     * thread; there is no UI here to tell them anything.
     */
    @Test
    fun `a radio that refuses the reply does not take the process down`() =
        runTest {
            gateway.failure = SecurityException("no SMS role")

            val service = start(respondVia("smsto:123", "ok"))

            assertThat(messages.outcomes).isNotEmpty()
            assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        }

    private fun respondVia(
        uri: String,
        text: String,
    ): Intent =
        Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse(uri))
            .putExtra(Intent.EXTRA_TEXT, text)

    /**
     * Starts the service the way Android does, with the host wired to this
     * test's scope, and runs whatever it launched to completion.
     */
    private fun TestScope.start(intent: Intent?): HeadlessSmsSendService {
        app.sendMessage = SendMessage(messages, gateway) { NOW }
        app.refuseComposeWhileLocked = RefuseComposeWhileLocked({ deviceLocked }, settings, notifier)
        app.applicationScope = this

        val service =
            Robolectric
                .buildService(HeadlessSmsSendService::class.java, intent)
                .create()
                .get()

        service.onStartCommand(intent, 0, START_ID)
        testScheduler.advanceUntilIdle()

        return service
    }

    private companion object {
        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L

        const val START_ID = 7
    }
}
