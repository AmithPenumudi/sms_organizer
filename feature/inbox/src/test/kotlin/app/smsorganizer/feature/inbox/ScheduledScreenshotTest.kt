package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.domain.ScheduledEntry
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/** TC-UI-01 for the Scheduled screen (step 2.6b): the list with a failed and a missed row, the empty state, exact
 * alarms off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScheduledScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun scheduledList() = capture("scheduled_list") { Scheduled(ScheduledUiState(entries = ROWS, isLoading = false)) }

    @Test
    fun scheduledListWithExactAlarmsOff() =
        capture("scheduled_exact_notice") {
            Scheduled(ScheduledUiState(entries = ROWS.drop(3), isLoading = false, exactAllowed = false))
        }

    @Test
    fun emptyScheduled() = capture("scheduled_empty") { Scheduled(ScheduledUiState(isLoading = false)) }

    @Test
    fun unreadableScheduled() =
        capture("scheduled_unreadable") { Scheduled(ScheduledUiState(isLoading = false, unreadable = true)) }

    @Composable
    private fun Scheduled(state: ScheduledUiState) {
        SmsOrganizerTheme(darkTheme = false, dynamicColor = false) {
            ScheduledScreen(
                state = state,
                onBack = {},
                onEdit = { _, _, _, _ -> },
                onCancel = {},
                onSendNow = { _, _ -> },
                onDiscard = { _, _ -> },
                onOpenExactSettings = {},
                onDismissNotice = {},
                now = NOW,
                zone = ZoneId.of("UTC"),
            )
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }

    private companion object {
        /** 14 December 2026, 09:00 UTC. */
        const val NOW = 1_797_238_800_000L
        const val HOUR = 3_600_000L

        private fun entry(
            id: Long,
            name: String,
            body: String,
            fireAt: Long,
            state: ScheduledState,
        ) = ScheduledEntry(ScheduledMessage(id, "+9198765000$id", body, -1, fireAt, state, NOW - HOUR), name)

        /** Synthetic rows (CLAUDE.md). */
        val ROWS =
            listOf(
                entry(1, "Sakura", "Missed the bus, there in 20", NOW - 3 * HOUR, ScheduledState.MISSED),
                entry(2, "Asha", "Happy birthday! Dinner at 8?", NOW - HOUR / 2, ScheduledState.FAILED),
                entry(6, "Ravi", "Ring me when you land", NOW - HOUR, ScheduledState.INTERRUPTED),
                entry(3, "Sakura", "Landed. Call you in the morning.", NOW + 2 * HOUR, ScheduledState.PENDING),
                entry(4, "Asha", "Rent is sent", NOW + 20 * HOUR, ScheduledState.PENDING),
                entry(5, "Ravi", "Reminder: the meeting moved to Friday", NOW + 3 * 24 * HOUR, ScheduledState.PENDING),
            )
    }
}
