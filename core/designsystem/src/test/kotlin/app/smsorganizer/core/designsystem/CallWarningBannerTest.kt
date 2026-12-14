package app.smsorganizer.core.designsystem

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The call warning itself (FR-S10, TC-CALL-04): nothing on a quiet phone, and words
 * that are **advice and never an accusation** -- the app knows a call is in
 * progress, not who is on it (`docs/06` §2.3).
 */
@RunWith(RobolectricTestRunner::class)
class CallWarningBannerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `no call, no warning, and nothing drawn in its place`() {
        compose.setContent {
            SmsOrganizerTheme { CompositionLocalProvider(LocalCallInProgress provides false) { CallWarningBanner() } }
        }

        compose.onNodeWithTag(CALL_WARNING_TAG).assertDoesNotExist()
    }

    @Test
    fun `a screen drawn with nothing provided shows no warning`() {
        compose.setContent { SmsOrganizerTheme { CallWarningBanner() } }

        compose.onNodeWithTag(CALL_WARNING_TAG).assertDoesNotExist()
    }

    @Test
    fun `during a call the warning is shown`() {
        compose.setContent {
            SmsOrganizerTheme { CompositionLocalProvider(LocalCallInProgress provides true) { CallWarningBanner() } }
        }

        compose.onNodeWithTag(CALL_WARNING_TAG).assertIsDisplayed()
    }

    /** FR-S10's own sentence, and the limit of what the app knows. */
    @Test
    fun `the words say what is true of every genuine caller, and accuse nobody`() {
        val words = RuntimeEnvironment.getApplication().getString(R.string.call_warning).lowercase()

        assertThat(words).contains("one-time code")
        assertThat(words).contains("no genuine bank")
        assertThat(words).contains("on a call")
        for (accusation in listOf("scam", "fraud", "criminal", "hacker", "stranger", "suspicious", "hang up")) {
            assertThat(words).doesNotContain(accusation)
        }
    }
}
