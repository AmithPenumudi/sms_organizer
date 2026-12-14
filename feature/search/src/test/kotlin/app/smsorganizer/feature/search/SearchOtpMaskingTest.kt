package app.smsorganizer.feature.search

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.MASK
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SearchResult
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A search result's quoted message.
 * The words are hidden while codes are masked (FR-S11, TC-CALL-05) and plain
 * otherwise, in both directions.
 */
@RunWith(RobolectricTestRunner::class)
class SearchOtpMaskingTest {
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
                    SearchScreen(
                        state = SearchUiState(query = "otp", results = listOf(result()), searched = "otp"),
                        onQueryChange = {},
                        onOpenResult = {},
                        onBack = {},
                        now = 1_796_490_000_000L,
                    )
                }
            }
        }

    private fun result() =
        SearchResult(
            threadId = 7,
            ref = MessageRef(1, MessageKind.SMS),
            displayName = "HDFC",
            body = "482913 is your OTP for HDFC Bank",
            timestamp = 1_796_463_660_000L,
        )
}
