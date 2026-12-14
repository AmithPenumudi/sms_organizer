package app.smsorganizer.feature.conversation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.smsorganizer.core.designsystem.CALL_WARNING_TAG
import app.smsorganizer.core.designsystem.LocalCallInProgress
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A conversation, whose bubbles can hold a one-time code.
 * The warning is the shared banner (`core:designsystem`, tested there); what is
 * asserted here is that **this screen shows it** while a call is in progress and
 * not otherwise (FR-S10, TC-CALL-01, TC-CALL-04), so that dropping it from one
 * screen is a failing test and not a screen that quietly does not warn.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationCallWarningTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `during a call the screen shows the warning`() {
        show(inCall = true)

        compose.onNodeWithTag(CALL_WARNING_TAG).assertIsDisplayed()
    }

    @Test
    fun `with no call the screen shows no warning`() {
        show(inCall = false)

        compose.onNodeWithTag(CALL_WARNING_TAG).assertDoesNotExist()
    }

    private fun show(inCall: Boolean) =
        compose.setContent {
            SmsOrganizerTheme {
                CompositionLocalProvider(LocalCallInProgress provides inCall) {
                    ConversationScreen(
                        state = ConversationUiState(title = "HDFC", isLoading = false),
                        onBack = {},
                        onDraftChange = {},
                        onSelectSim = {},
                        onSend = {},
                        onRetry = {},
                        onDownload = {},
                        onBlockSender = {},
                        onForward = {},
                        onToggleSelection = {},
                        onClearSelection = {},
                        onDeleteSelected = {},
                        onMarkSelectedRead = {},
                        onUndoDelete = {},
                    )
                }
            }
        }
}
