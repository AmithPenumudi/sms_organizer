package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsWaiting
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/** Step 2.33 (`docs/10` rule 16): what was refused says so, and offers what can still be done. */
@RunWith(RobolectricTestRunner::class)
class ConversationRefusalTest {
    @get:Rule
    val compose = createComposeRule()

    private val retried = mutableListOf<Long>()

    /** TC-TX-08. */
    @Test
    fun `a send with no answer after an hour says so and offers Retry`() {
        show(outgoing(MessageBox.OUTBOX, ageMs = HOUR))

        compose.onNodeWithText("May not have been sent", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.retry(1)).assertIsDisplayed()
        // The risk of the Retry is said beside it, not left to be found out.
        compose.onNodeWithText("could send it twice", substring = true, useUnmergedTree = true).assertIsDisplayed()
        assertThat(retried).isEmpty()

        compose.onNodeWithTag(ConversationTestTags.retry(1)).performClick()

        assertThat(retried).containsExactly(1L)
    }

    @Test
    fun `a send still within the hour is just sending`() {
        show(outgoing(MessageBox.OUTBOX, ageMs = HOUR - 1))

        compose.onNodeWithTag(ConversationTestTags.retry(1)).assertDoesNotExist()
    }

    /** Retry reads the SMS table by id, so on a picture message it would send some other text. */
    @Test
    fun `a picture message offers no Retry`() {
        show(outgoing(MessageBox.FAILED, ageMs = HOUR).copy(kind = MessageKind.MMS))

        compose.onNodeWithTag(ConversationTestTags.retry(1)).assertDoesNotExist()
    }

    /** TC-MMS-07. */
    @Test
    fun `with no MMS stack the waiting row says why and offers no download`() {
        show(waiting(), canFetchMms = false)

        compose
            .onNodeWithText("cannot download picture messages", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onAllNodesWithTag(ConversationTestTags.download(1)).assertCountEquals(0)
    }

    private fun outgoing(
        box: MessageBox,
        ageMs: Long,
    ) = Message(
        id = 1,
        threadId = 7,
        address = "+919876500000",
        body = "See you at 7",
        timestamp = NOW - ageMs,
        box = box,
        isRead = true,
    )

    private fun waiting() =
        outgoing(MessageBox.INBOX, ageMs = 0).copy(
            body = "",
            kind = MessageKind.MMS,
            waiting = MmsWaiting(sizeBytes = 1_000, expiresAt = null, failed = false),
        )

    private fun show(
        message: Message,
        canFetchMms: Boolean = true,
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state =
                    ConversationUiState(
                        title = "Sakura",
                        messages = listOf(message),
                        isLoading = false,
                        canFetchMms = canFetchMms,
                    ),
                onBack = {},
                onDraftChange = {},
                onSelectSim = {},
                onSend = {},
                onRetry = { retried += it },
                onDownload = {},
                onBlockSender = {},
                onForward = {},
                onToggleSelection = {},
                onClearSelection = {},
                onDeleteSelected = {},
                onMarkSelectedRead = {},
                onUndoDelete = {},
                now = NOW,
                zone = ZoneId.of("UTC"),
            )
        }
    }

    private companion object {
        const val NOW = 1_796_490_000_000L
        const val HOUR = 3_600_000L
    }
}
