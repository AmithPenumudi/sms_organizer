package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.smsorganizer.core.domain.AutoClean
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Step 2.29: the warning says a number, and says "within a day" only of what one run can take. */
@RunWith(RobolectricTestRunner::class)
class BlockWarningDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `it counts what goes now and what goes later`() {
        show(AutoClean.BlockImpact(now = 340, later = 2, days = 30))

        compose.onNodeWithText("your 340 messages with them within a day", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2 newer messages as they get older than 30 days", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Pinning or saving them does not protect these", substring = true).assertIsDisplayed()
    }

    @Test
    fun `more than a run takes is not promised within a day`() {
        show(AutoClean.BlockImpact(now = AutoClean.CAP_PER_RUN + 1, later = 0, days = 30))

        compose.onNodeWithText("over the next days", substring = true).assertIsDisplayed()
    }

    private fun show(impact: AutoClean.BlockImpact) =
        compose.setContent { BlockWarningDialog(impact, onConfirm = {}, onCancel = {}) }
}
