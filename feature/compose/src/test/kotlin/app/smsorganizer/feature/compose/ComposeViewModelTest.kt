package app.smsorganizer.feature.compose

import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.Sim
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * TC-TX-05 (docs/07 §3.8): writing a message to somebody who is not already a
 * thread, whether the user started it or another app did.
 *
 * The real [SendMessage] over fake repositories, not a fake use case: what this
 * screen has to get right is the three values it hands over -- recipient, text
 * and SIM -- and a fake use case would record whatever it was given without any
 * of the rules that make those values wrong.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val sims = FakeSimRepository()
    private val contacts = FakeContactRepository()
    private val scheduled = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()

    @Before
    fun useTheTestDispatcher() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun releaseTheMainDispatcher() {
        Dispatchers.resetMain()
    }

    /** TC-CONT-04. */
    @Test
    fun `a picked contact's number goes in the recipient box, with contacts access refused too`() =
        runTest(dispatcher) {
            contacts.permitted = false
            contacts.answers = false
            contacts.picked = mapOf(PICKED to "+919876500000")
            val viewModel = viewModel(body = "hi")

            viewModel.onContactPicked(PICKED)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.recipient).isEqualTo("+919876500000")
            assertThat(viewModel.uiState.value.canSend).isTrue()
            assertThat(viewModel.uiState.value.contactPickFailed).isFalse()
        }

    /** TC-CONT-04. */
    @Test
    fun `a pick with no readable number says so, keeps what was typed, and typing clears it`() =
        runTest(dispatcher) {
            val viewModel = viewModel()
            viewModel.onRecipientChange("98765")

            viewModel.onContactPicked(PICKED)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.recipient).isEqualTo("98765")
            assertThat(viewModel.uiState.value.contactPickFailed).isTrue()

            viewModel.onRecipientChange("987650")
            assertThat(viewModel.uiState.value.contactPickFailed).isFalse()
        }

    @Test
    fun `a new message starts empty and cannot be sent`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            assertThat(viewModel.uiState.value.recipient).isEmpty()
            assertThat(viewModel.uiState.value.draft).isEmpty()
            assertThat(viewModel.uiState.value.canSend).isFalse()
        }

    @Test
    fun `an address and a body from the intent are already in the boxes`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "+919876500000", body = "dinner at 8?")

            assertThat(viewModel.uiState.value.recipient).isEqualTo("+919876500000")
            assertThat(viewModel.uiState.value.draft).isEqualTo("dinner at 8?")
            assertThat(viewModel.uiState.value.canSend).isTrue()
        }

    @Test
    fun `a recipient with nothing written to them cannot be sent`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "123")

            assertThat(viewModel.uiState.value.canSend).isFalse()
        }

    @Test
    fun `a message with nobody to send it to cannot be sent`() =
        runTest(dispatcher) {
            val viewModel = viewModel(body = "shared from a browser")

            assertThat(viewModel.uiState.value.canSend).isFalse()
        }

    @Test
    fun `a recipient of spaces is nobody`() =
        runTest(dispatcher) {
            val viewModel = viewModel(body = "hi")

            viewModel.onRecipientChange("   ")

            assertThat(viewModel.uiState.value.canSend).isFalse()
        }

    @Test
    fun `typing a recipient and a message is enough to send`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.onRecipientChange("123")
            viewModel.onDraftChange("hi")

            assertThat(viewModel.uiState.value.canSend).isTrue()
        }

    @Test
    fun `sending hands the radio the recipient and the text`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "+919876500000", body = "on my way")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            val sent = gateway.sent.single()
            assertThat(sent.address).isEqualTo("+919876500000")
            assertThat(sent.body).isEqualTo("on my way")
        }

    /** Step 2.19, ADR-0047: a blocked contact is not messaged, and the words come back with a reason. */
    @Test
    fun `sending to a blocked contact keeps the words, stores nothing and says why`() =
        runTest(dispatcher) {
            allowed = false
            val viewModel = viewModel(address = "+919876500000", body = "on my way")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEqualTo("on my way")
            assertThat(viewModel.uiState.value.scheduleNotice).isEqualTo(ScheduleNotice.RecipientBlocked)
            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `scheduling to a blocked contact keeps the words, makes no row and says why`() =
        runTest(dispatcher) {
            allowed = false
            val viewModel = viewModel(address = "+919876500000", body = "happy birthday")

            viewModel.onSchedule(LATER)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEqualTo("happy birthday")
            assertThat(viewModel.uiState.value.scheduleNotice).isEqualTo(ScheduleNotice.RecipientBlocked)
            assertThat(scheduled.rows).isEmpty()
        }

    /**
     * Cleared on the way out, not left in the box: the row exists from the
     * moment `SendMessage` has written it, so the words are in the thread the
     * user is about to be shown. Leaving them here would show the message twice
     * and invite a second send of it.
     */
    @Test
    fun `the words are cleared once they have been sent`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "123", body = "hi")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEmpty()
        }

    /**
     * The point of the screen: the user ends up in the thread their message
     * started, not back where they were with no sign of it.
     */
    @Test
    fun `once sent, the thread the message landed in is reported`() =
        runTest(dispatcher) {
            messages.threadIdFor = { 42L }
            val viewModel = viewModel(address = "123", body = "hi")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.sentThreadId.value).isEqualTo(42L)
        }

    /**
     * Cleared once acted on, or coming back from the thread would bounce the
     * user straight into it again -- and a rotation would re-read it.
     */
    @Test
    fun `the thread is reported once`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "123", body = "hi")
            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            viewModel.onThreadOpened()

            assertThat(viewModel.sentThreadId.value).isNull()
        }

    @Test
    fun `nothing is sent for an empty message, however hard the button is pressed`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "123")

            viewModel.onSend()
            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(gateway.sent).isEmpty()
            assertThat(viewModel.sentThreadId.value).isNull()
        }

    /**
     * The guard is not only about the radio: the words are cleared on the way
     * past, so without it a press of a disabled button would lose what the user
     * typed. The same gap a mutation found in the conversation screen (1.4d).
     */
    @Test
    fun `a send that cannot happen leaves the typed words where they are`() =
        runTest(dispatcher) {
            val viewModel = viewModel(body = "typed, with nobody to send it to")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEqualTo("typed, with nobody to send it to")
        }

    /**
     * `SendMessage` rethrows on purpose, for the receiver and the service that
     * have to log it. Here there is nothing above to catch it, and an exception
     * escaping a `viewModelScope` coroutine takes the process down.
     */
    @Test
    fun `a send the platform refuses does not take the app down`() =
        runTest(dispatcher) {
            gateway.failure = SecurityException("no SMS role")
            val viewModel = viewModel(address = "123", body = "hi")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            // Written, then marked failed: the message is in the thread with a
            // Retry on it rather than lost.
            assertThat(messages.outcomes).isNotEmpty()
        }

    /**
     * A refused send must not navigate. There is a thread -- the row was
     * written -- but dropping the user into it while the composer still holds
     * their words would show the message twice.
     */
    @Test
    fun `a refused send does not report a thread`() =
        runTest(dispatcher) {
            gateway.failure = SecurityException("no SMS role")
            val viewModel = viewModel(address = "123", body = "hi")

            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.sentThreadId.value).isNull()
        }

    @Test
    fun `a single-SIM phone is offered no choice and sends on the platform default`() =
        runTest(dispatcher) {
            sims.sims = listOf(JIO)
            val viewModel = viewModel(address = "123", body = "hi")
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.offersSimChoice).isFalse()
            assertThat(viewModel.uiState.value.sendingSubscriptionId).isEqualTo(Message.UNKNOWN_SUBSCRIPTION)
        }

    /**
     * No thread means no history to default to, so the first SIM in slot order
     * is the one shown -- the picker has to be showing one of its own options.
     */
    @Test
    fun `a dual-SIM phone starts on the first SIM`() =
        runTest(dispatcher) {
            sims.sims = listOf(JIO, AIRTEL)
            val viewModel = viewModel(address = "123", body = "hi")
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.offersSimChoice).isTrue()
            assertThat(viewModel.uiState.value.sendingSim).isEqualTo(JIO)
        }

    @Test
    fun `the message goes out on the SIM the user picked`() =
        runTest(dispatcher) {
            sims.sims = listOf(JIO, AIRTEL)
            val viewModel = viewModel(address = "123", body = "hi")
            testScheduler.advanceUntilIdle()

            viewModel.onSelectSim(AIRTEL.subscriptionId)
            viewModel.onSend()
            testScheduler.advanceUntilIdle()

            assertThat(gateway.sent.single().subscriptionId).isEqualTo(AIRTEL.subscriptionId)
        }

    @Test
    fun `the SIM list is read once for the whole screen`() =
        runTest(dispatcher) {
            sims.sims = listOf(JIO, AIRTEL)
            val viewModel = viewModel()
            testScheduler.advanceUntilIdle()

            viewModel.onRecipientChange("123")
            viewModel.onDraftChange("hi")
            testScheduler.advanceUntilIdle()

            assertThat(sims.reads).isEqualTo(1)
        }

    @Test
    fun `scheduling stores the message, arms it, clears the box and says when`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "+919876500000", body = "happy birthday")
            testScheduler.advanceUntilIdle()

            viewModel.onSchedule(LATER)
            testScheduler.advanceUntilIdle()

            assertThat(scheduled.rows.values.map { it.body }).containsExactly("happy birthday")
            assertThat(alarms.armed.values).containsExactly(LATER)
            assertThat(viewModel.uiState.value.draft).isEmpty()
            assertThat(viewModel.uiState.value.scheduleNotice).isEqualTo(ScheduleNotice.Scheduled(LATER))
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a schedule that could not be stored keeps the words and says so`() =
        runTest(dispatcher) {
            scheduled.failure = IllegalStateException("disk")
            val viewModel = viewModel(address = "+919876500000", body = "happy birthday")
            testScheduler.advanceUntilIdle()

            viewModel.onSchedule(LATER)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEqualTo("happy birthday")
            assertThat(viewModel.uiState.value.scheduleNotice).isEqualTo(ScheduleNotice.Failed)
        }

    @Test
    fun `a time that has passed schedules nothing and keeps the words`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "+919876500000", body = "happy birthday")
            testScheduler.advanceUntilIdle()

            viewModel.onSchedule(NOW)
            testScheduler.advanceUntilIdle()

            assertThat(scheduled.rows).isEmpty()
            assertThat(viewModel.uiState.value.draft).isEqualTo("happy birthday")
            assertThat(viewModel.uiState.value.scheduleNotice).isEqualTo(ScheduleNotice.Failed)
        }

    @Test
    fun `scheduling with nothing to send does nothing at all`() =
        runTest(dispatcher) {
            val viewModel = viewModel()
            testScheduler.advanceUntilIdle()

            viewModel.onSchedule(LATER)
            testScheduler.advanceUntilIdle()

            assertThat(scheduled.rows).isEmpty()
            assertThat(viewModel.uiState.value.scheduleNotice).isNull()
        }

    @Test
    fun `the notice goes when it is dismissed`() =
        runTest(dispatcher) {
            val viewModel = viewModel(address = "+919876500000", body = "hi")
            testScheduler.advanceUntilIdle()
            viewModel.onSchedule(LATER)
            testScheduler.advanceUntilIdle()

            viewModel.onScheduleNoticeDismissed()

            assertThat(viewModel.uiState.value.scheduleNotice).isNull()
        }

    @Test
    fun `whether the alarm would be exact is the alarm scheduler's answer`() {
        alarms.exact = false
        assertThat(viewModel().canScheduleExact()).isFalse()
        alarms.exact = true
        assertThat(viewModel().canScheduleExact()).isTrue()
    }

    /** Whether the recipient may be messaged: set to false for the blocked-contact cases (step 2.19). */
    private var allowed = true
    private val guard = RecipientGuard { allowed }

    /** TC-TX-07: nothing was stored, so the words come back and the screen says so. */
    @Test
    fun `a send that stored nothing keeps the words and says it failed`() =
        runTest(dispatcher) {
            messages.insertOutgoingFailure = SecurityException("refused")
            val viewModel = viewModel(address = "+919876500000", body = "dinner at 8?")

            viewModel.onSend()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.draft).isEqualTo("dinner at 8?")
            assertThat(viewModel.uiState.value.sendFailure).isEqualTo(SendFailure.NothingSaved)
        }

    /** Stored and marked failed: the words are in the thread, so they do not come back to be sent twice. */
    @Test
    fun `a send the radio refused says so and opens the message when asked`() =
        runTest(dispatcher) {
            gateway.failure = IllegalStateException("no SIM")
            val viewModel = viewModel(address = "+919876500000", body = "dinner at 8?")

            viewModel.onSend()
            advanceUntilIdle()

            val failure = viewModel.uiState.value.sendFailure
            assertThat(failure).isInstanceOf(SendFailure.Stored::class.java)
            assertThat(viewModel.uiState.value.draft).isEmpty()
            assertThat(viewModel.sentThreadId.value).isNull()

            viewModel.onOpenFailed()

            assertThat(viewModel.sentThreadId.value).isEqualTo((failure as SendFailure.Stored).threadId)
        }

    @Test
    fun `editing the message takes the failure away`() =
        runTest(dispatcher) {
            messages.insertOutgoingFailure = SecurityException("refused")
            val viewModel = viewModel(address = "+919876500000", body = "dinner at 8?")
            viewModel.onSend()
            advanceUntilIdle()

            viewModel.onDraftChange("dinner at 9?")

            assertThat(viewModel.uiState.value.sendFailure).isNull()
        }

    /**
     * TC-TX-10: the row is stored, the radio refuses, and marking the row failed throws too. The words are in the
     * thread, so giving them back would put a second row and perhaps a second SMS there. Fakes; never seen on a phone.
     */
    @Test
    fun `a failure after the row is stored is not reported as nothing saved`() =
        runTest(dispatcher) {
            gateway.failure = IllegalStateException("no SIM")
            messages.recordSendOutcomeFailure = IllegalStateException("provider refused the update")
            val viewModel = viewModel(address = "+919876500000", body = "dinner at 8?")

            viewModel.onSend()
            advanceUntilIdle()

            assertThat(messages.sent).hasSize(1)
            assertThat(viewModel.uiState.value.draft).isEmpty()
            assertThat(viewModel.uiState.value.sendFailure).isInstanceOf(SendFailure.Stored::class.java)
        }

    private fun viewModel(
        address: String? = null,
        body: String? = null,
    ) = ComposeViewModel(
        sendMessage = SendMessage(messages, gateway, guard) { NOW },
        simRepository = sims,
        scheduleMessage = ScheduleMessage(scheduled, alarms, guard, { NOW }) { _, _ -> },
        contacts = contacts,
        address = address,
        body = body,
    )

    private companion object {
        const val PICKED = "content://com.android.contacts/data/phones/7"

        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L
        const val LATER = NOW + 3_600_000L

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)
    }
}
