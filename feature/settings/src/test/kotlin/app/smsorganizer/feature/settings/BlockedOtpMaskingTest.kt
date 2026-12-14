package app.smsorganizer.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.MASK
import app.smsorganizer.core.model.BlockedConversation
import app.smsorganizer.core.model.ConversationSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A blocked conversation's preview.
 * The words are hidden while codes are masked (FR-S11, TC-CALL-05) and plain
 * otherwise, in both directions.
 */
@RunWith(RobolectricTestRunner::class)
class BlockedOtpMaskingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `while masked the preview hides the code`() {
        show(masking = true)

        compose.onNodeWithText("$MASK is your OTP", substring = true).assertIsDisplayed()
        compose.onNodeWithText("482913", substring = true).assertDoesNotExist()
    }

    @Test
    fun `with masking off the preview shows the code`() {
        show(masking = false)

        compose.onNodeWithText("482913 is your OTP", substring = true).assertIsDisplayed()
    }

    private fun show(masking: Boolean) =
        compose.setContent {
            SmsOrganizerTheme {
                CompositionLocalProvider(LocalMaskOtp provides masking) {
                    BlockedScreen(
                        state =
                            BlockedUiState(
                                conversations = listOf(BlockedConversation(summary(), emptyList())),
                                isLoading = false,
                            ),
                        onEvent = {},
                        now = 1_796_490_000_000L,
                    )
                }
            }
        }

    private fun summary() =
        ConversationSummary(
            threadId = 7,
            displayName = "HDFC",
            snippet = "482913 is your OTP for HDFC Bank",
            timestamp = 1_796_463_660_000L,
            isRead = false,
        )
}
