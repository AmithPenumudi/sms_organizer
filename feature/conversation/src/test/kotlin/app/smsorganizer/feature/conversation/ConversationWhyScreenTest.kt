package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.feature.conversation.components.nameRes
import app.smsorganizer.feature.conversation.components.reasonRes
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.ZoneId

/**
 * "Why this category?" on the conversation screen (step 2.2d): the overflow
 * item and the dialog it opens. Its own class: `ConversationScreenTest` is at
 * detekt's size limit, and this is one feature.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationWhyScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `Why this category is offered in the overflow and reported once`() {
        val asked = mutableListOf<Unit>()
        show(state(), onWhy = { asked += Unit })

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithTag(ConversationTestTags.WHY_CATEGORY).performClick()

        assertThat(asked).hasSize(1)
    }

    @Test
    fun `without the callback there is no Why item`() {
        show(state())

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.WHY_CATEGORY).assertDoesNotExist()
    }

    @Test
    fun `a thread with no messages has nothing to explain`() {
        show(state(messages = emptyList()), onWhy = {})

        compose.onNodeWithTag(ConversationTestTags.MENU).assertDoesNotExist()
    }

    @Test
    fun `an explanation shows its category and its reason, and Close dismisses it`() {
        val dismissed = mutableListOf<Unit>()
        show(
            state().copy(explanation = CategoryExplanation(Category.TRANSACTIONAL, Basis.YOUR_CHOICE)),
            onDismissWhy = { dismissed += Unit },
        )

        compose.onNodeWithTag(ConversationTestTags.WHY_DIALOG).assertIsDisplayed()
        compose.onNodeWithText("In Transactions").assertIsDisplayed()
        compose
            .onNodeWithTag(ConversationTestTags.WHY_REASON)
            .assertTextContains("You moved this sender here", substring = true)
        compose.onNodeWithText("Close").performClick()

        assertThat(dismissed).hasSize(1)
    }

    /** A thread with nothing received says so, and does not promise a sorting (step 2.34). */
    @Test
    fun `a thread with nothing received is told there is nothing to sort`() {
        show(state().copy(explanation = CategoryExplanation(Category.PERSONAL, Basis.NOTHING_RECEIVED)))

        compose
            .onNodeWithTag(ConversationTestTags.WHY_REASON)
            .assertTextContains("Nothing has been received in this conversation", substring = true)
        compose.onNodeWithText("not been sorted yet", substring = true).assertDoesNotExist()
    }

    /** Every basis has words of its own, and no two say the same thing. */
    @Test
    fun `every basis is explained in its own words`() {
        val strings = Basis.entries.map { it.reasonRes() }

        assertThat(strings.toSet()).hasSize(Basis.entries.size)
    }

    /** The sentence says "In Transactions" and the tab says "Transactions": the same word. */
    @Test
    fun `each category is named as its tab is`() {
        val context = RuntimeEnvironment.getApplication()

        assertThat(context.getString(Category.PERSONAL.nameRes())).isEqualTo("Personal")
        assertThat(context.getString(Category.TRANSACTIONAL.nameRes())).isEqualTo("Transactions")
        assertThat(context.getString(Category.PROMOTIONAL.nameRes())).isEqualTo("Promotions")
    }

    @Test
    fun `no explanation draws no dialog`() {
        show(state())

        compose.onNodeWithTag(ConversationTestTags.WHY_DIALOG).assertDoesNotExist()
    }

    private fun show(
        state: ConversationUiState,
        onWhy: (() -> Unit)? = null,
        onDismissWhy: () -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = state,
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
                onWhyThisCategory = onWhy,
                onDismissWhy = onDismissWhy,
                now = NOW,
                zone = ZoneId.of("UTC"),
            )
        }
    }

    private fun state(messages: List<Message> = listOf(received())) =
        ConversationUiState(title = "Sakura", messages = messages, isLoading = false)

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = NOW,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private companion object {
        const val NOW = 1_764_000_000_000L
    }
}
