package app.smsorganizer.feature.compose

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The seam between the ViewModel and the screen: what happens after a message
 * has actually gone (TC-TX-05).
 *
 * Worth its own test rather than being left to the two sides' own tests,
 * because "navigate once, and only once" is a property of neither side alone.
 * A one-shot event read as state is the classic way to open the same screen
 * twice -- once when it is set, and again on the next recomposition.
 */
@RunWith(RobolectricTestRunner::class)
class ComposeRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()

    @Test
    fun `sending opens the thread the message landed in, once`() {
        messages.threadIdFor = { 42L }
        val opened = mutableListOf<Long>()
        show(onSent = { opened += it })

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()
        // A second composition pass: the event must not still be sitting there
        // waiting to fire again.
        compose.waitForIdle()

        assertThat(opened).containsExactly(42L)
    }

    @Test
    fun `nothing is opened until something has been sent`() {
        val opened = mutableListOf<Long>()
        show(onSent = { opened += it })

        compose.waitForIdle()

        assertThat(opened).isEmpty()
    }

    private fun show(onSent: (Long) -> Unit) {
        val viewModel =
            ComposeViewModel(
                sendMessage = SendMessage(messages, gateway, RecipientGuard { true }) { NOW },
                simRepository = FakeSimRepository(),
                scheduleMessage =
                    ScheduleMessage(
                        FakeScheduledMessageRepository(),
                        FakeAlarmScheduler(),
                        RecipientGuard { true },
                        { NOW },
                    ) { _, _ -> },
                address = "+919876500000",
                body = "on my way",
            )

        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                ComposeRoute(viewModel = viewModel, onBack = {}, onSent = onSent)
            }
        }
    }

    private companion object {
        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L
    }
}
