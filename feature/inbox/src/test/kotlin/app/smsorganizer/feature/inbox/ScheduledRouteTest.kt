package app.smsorganizer.feature.inbox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.ObserveScheduled
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Scheduled route (FR-M21, step 2.6b): the real view model over fakes, and the re-read when the screen is
 * resumed. */
@RunWith(RobolectricTestRunner::class)
class ScheduledRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private var back = 0

    private fun show() {
        val viewModel =
            ScheduledViewModel(
                ObserveScheduled(repo, FakeContactRepository()) { _, _ -> },
                ScheduleMessage(repo, alarms, { NOW }) { _, _ -> },
                FakeSimRepository(),
            )
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) { ScheduledRoute(viewModel = viewModel, onBack = { back++ }) }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a message is listed and cancelling it, once confirmed, takes it off the list and off the clock`() {
        val id = runBlocking { repo.add("+919876500000", "hello", 3, NOW + 3_600_000L, createdAt = NOW) }
        show()

        compose.onNodeWithTag(InboxTestTags.scheduledRow(id)).assertExists()
        compose.onNodeWithTag(InboxTestTags.scheduledCancel(id)).performClick()
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_CANCEL_CONFIRM).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithTag(InboxTestTags.scheduledRow(id)).assertCountEquals(0)
        compose.onNodeWithTag(InboxTestTags.SCHEDULED_EMPTY).assertExists()
        assertThat(alarms.cancelled).contains(id)
    }

    @Test
    fun `granting exact alarms on the system page and coming back removes the notice`() {
        alarms.exact = false
        show()
        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertExists()

        alarms.exact = true
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()

        compose.onAllNodesWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertCountEquals(0)
    }

    @Test
    fun `back goes back`() {
        show()

        compose.onNodeWithTag(InboxTestTags.SCHEDULED_BACK).performClick()

        assertThat(back).isEqualTo(1)
    }

    private companion object {
        /** 14 December 2026, 09:00 UTC. */
        const val NOW = 1_797_238_800_000L
    }
}
