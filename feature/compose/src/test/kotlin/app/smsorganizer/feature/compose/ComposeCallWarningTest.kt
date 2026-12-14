package app.smsorganizer.feature.compose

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
 * The composer, which opens with a forwarded message in it: forwarding a code is what a caller on the phone asks for.
 * The warning is the shared banner (`core:designsystem`, tested there); what is
 * asserted here is that **this screen shows it** while a call is in progress and
 * not otherwise (FR-S10, TC-CALL-01, TC-CALL-04), so that dropping it from one
 * screen is a failing test and not a screen that quietly does not warn.
 */
@RunWith(RobolectricTestRunner::class)
class ComposeCallWarningTest {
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
                    ComposeScreen(
                        state = ComposeUiState(),
                        onBack = {},
                        onRecipientChange = {},
                        onDraftChange = {},
                        onSelectSim = {},
                        onSend = {},
                    )
                }
            }
        }
}
