package app.smsorganizer.feature.compose

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TC-TX-07: what the composer shows for a send that failed. */
@RunWith(RobolectricTestRunner::class)
class ComposeSendFailureTest {
    @get:Rule
    val compose = createComposeRule()

    private var opened = 0

    @Test
    fun `nothing saved is said, with no conversation to open`() {
        show(SendFailure.NothingSaved)

        compose.onNodeWithText("nothing was saved", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ComposeTestTags.OPEN_FAILED).assertDoesNotExist()
    }

    @Test
    fun `a stored failure is said, and its conversation can be opened`() {
        show(SendFailure.Stored(threadId = 7))

        compose.onNodeWithTag(ComposeTestTags.SEND_FAILURE).assertIsDisplayed()
        compose.onNodeWithTag(ComposeTestTags.OPEN_FAILED).performClick()

        assertThat(opened).isEqualTo(1)
    }

    private fun show(failure: SendFailure) =
        compose.setContent {
            SmsOrganizerTheme {
                ComposeScreen(
                    state = ComposeUiState(recipient = "+919876500000", sendFailure = failure),
                    onBack = {},
                    onRecipientChange = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                    onOpenFailed = { opened++ },
                )
            }
        }
}
