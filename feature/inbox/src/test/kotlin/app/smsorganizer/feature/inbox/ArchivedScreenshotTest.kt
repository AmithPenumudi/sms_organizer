package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.model.ConversationSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** TC-UI-01 for the Archived folder (step 2.5a): with rows, with the undo bar, and empty. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchivedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun archivedFolder() =
        capture("archived_list") { Archived(ArchivedUiState(conversations = ROWS, isLoading = false)) }

    @Test
    fun archivedFolderAfterBringingOneBack() =
        capture("archived_unarchive_undo") {
            Archived(ArchivedUiState(conversations = ROWS.drop(1), isLoading = false, unarchived = ArchivedNotice(1)))
        }

    @Test
    fun emptyArchivedFolder() = capture("archived_empty") { Archived(ArchivedUiState(isLoading = false)) }

    @Composable
    private fun Archived(state: ArchivedUiState) {
        SmsOrganizerTheme(darkTheme = false, dynamicColor = false) {
            ArchivedScreen(
                state = state,
                onBack = {},
                onOpenConversation = {},
                onUnarchive = {},
                onUndo = {},
                now = NOW,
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
        const val NOW = 1_796_490_000_000L

        /** Synthetic rows (CLAUDE.md). */
        val ROWS =
            listOf(
                ConversationSummary(
                    1,
                    "Sakura",
                    "See you at 7",
                    NOW - 3 * 60 * 60 * 1_000L,
                    isRead = true,
                    isPinned = true,
                ),
                ConversationSummary(
                    2,
                    "JD-SWIGGY-P",
                    "FLAT 60% OFF on your next 3 orders.",
                    NOW - 30 * 60 * 60 * 1_000L,
                    isRead = true,
                ),
                ConversationSummary(
                    3,
                    "VM-ICICIB-T",
                    "123456 is your OTP. Do not share.",
                    NOW - 9 * 24 * 60 * 60 * 1_000L,
                    isRead = true,
                ),
            )
    }
}
