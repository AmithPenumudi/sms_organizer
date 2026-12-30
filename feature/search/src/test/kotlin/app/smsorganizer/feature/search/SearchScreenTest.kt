package app.smsorganizer.feature.search

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SearchResult
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-SRCH-01 and TC-UI-03 (docs/07 §3.11, §3.12): the search screen's three
 * states, and what a tap on a result reports.
 *
 * Robolectric rather than an emulator, so these run on every push. TC-UI-05 --
 * the screenshots -- is `SearchScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a result shows who it is from, what it says and when`() {
        showSearch(found("the keys are with the guard"))

        compose.onNodeWithText("Sakura").assertExists()
        compose.onNodeWithText("the keys are with the guard").assertExists()
        // The formatter's output and not a literal: which string "9:41 am" is
        // depends on the locale, and choosing the format is
        // `ConversationTimestampTest`'s job.
        compose.onNodeWithText(formatConversationTimestamp(SENT, NOW)).assertExists()
    }

    @Test
    fun `tapping a result says which message was tapped, not only which thread`() {
        val tapped = mutableListOf<SearchResult>()
        val sms = result(ref = MessageRef(id = 1, kind = MessageKind.SMS), body = "the keys are in the drawer")
        val mms = result(ref = MessageRef(id = 1, kind = MessageKind.MMS), body = "here are the keys")
        showSearch(
            SearchUiState(query = "keys", searched = "keys", results = listOf(sms, mms)),
            onOpenResult = { tapped += it },
        )

        compose.onNodeWithTag(SearchTestTags.result(mms.ref)).performClick()

        // Both tables count `_id` from 1 (docs/04 §3), so the thread alone --
        // or the id alone -- would open the wrong message of the two.
        assertThat(tapped.single().ref).isEqualTo(MessageRef(id = 1, kind = MessageKind.MMS))
    }

    @Test
    fun `an empty field asks the question instead of answering it`() {
        showSearch(SearchUiState())

        compose.onNodeWithTag(SearchTestTags.PROMPT).assertExists()
        // Not "No messages found", which would be a claim about the phone that
        // nothing has been asked of yet. The words and not only the tag: the two
        // states are one composable told what to say (`SearchScreen`), so the
        // tag being right is no evidence that the sentence under it is.
        compose.onNodeWithText("Search your messages").assertExists()
        compose.onNodeWithText("By what a message says, or who it is from.").assertExists()
        compose.onAllNodesWithTag(SearchTestTags.EMPTY).assertCountEquals(0)
    }

    @Test
    fun `a search that found nothing quotes back what was looked for`() {
        showSearch(SearchUiState(query = "insurance", searched = "insurance"))

        compose.onNodeWithTag(SearchTestTags.EMPTY).assertExists()
        // So a typo reads as a typo rather than as an empty inbox.
        compose.onNodeWithText("Nothing matches “insurance”.").assertExists()
    }

    @Test
    fun `what is typed is reported as it is typed`() {
        val typed = mutableListOf<String>()
        showSearch(SearchUiState(), onQueryChange = { typed += it })

        compose.onNodeWithTag(SearchTestTags.FIELD).performTextInput("keys")

        assertThat(typed).containsExactly("keys")
    }

    @Test
    fun `there is nothing to clear until something has been typed`() {
        showSearch(SearchUiState())

        // A cross beside an empty field is a control that does nothing.
        compose.onAllNodesWithTag(SearchTestTags.CLEAR).assertCountEquals(0)
    }

    @Test
    fun `clearing the field empties the query`() {
        val typed = mutableListOf<String>()
        showSearch(found("the keys are with the guard"), onQueryChange = { typed += it })

        compose.onNodeWithTag(SearchTestTags.CLEAR).performClick()

        assertThat(typed).containsExactly("")
    }

    /** TC-UI-03: the two controls in the bar have no words of their own. */
    @Test
    fun `the icons are described for a screen reader`() {
        showSearch(found("the keys are with the guard"))

        compose.onNodeWithContentDescription("Back").assertExists()
        compose.onNodeWithContentDescription("Clear").assertExists()
    }

    @Test
    fun `the way back is reported`() {
        var backs = 0
        showSearch(SearchUiState(), onBack = { backs++ })

        compose.onNodeWithTag(SearchTestTags.BACK).performClick()

        assertThat(backs).isEqualTo(1)
    }

    @Test
    fun `a matching draft is marked as one`() {
        val draft = result(body = "the keys are with me").copy(isDraft = true)
        showSearch(SearchUiState(query = "keys", searched = "keys", results = listOf(draft)))

        // The row is one merged node, so the words on it are the words a screen reader says.
        compose.onNodeWithText("Draft: the keys are with me").assertExists()
    }

    private fun showSearch(
        state: SearchUiState,
        onQueryChange: (String) -> Unit = {},
        onOpenResult: (SearchResult) -> Unit = {},
        onBack: () -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            SearchScreen(
                state = state,
                onQueryChange = onQueryChange,
                onOpenResult = onOpenResult,
                onBack = onBack,
                now = NOW,
            )
        }
    }

    /** One match for "keys", searched for and found. */
    private fun found(body: String) =
        SearchUiState(
            query = "keys",
            searched = "keys",
            results = listOf(result(body = body)),
        )

    private fun result(
        ref: MessageRef = MessageRef(id = 12, kind = MessageKind.SMS),
        body: String,
        displayName: String = "Sakura",
    ) = SearchResult(
        threadId = 7,
        ref = ref,
        displayName = displayName,
        body = body,
        timestamp = SENT,
    )

    private companion object {
        /** 4 December 2026, 17:00 UTC, and a message sent at 09:41 the same day. */
        const val NOW = 1_796_490_000_000L
        const val SENT = 1_796_463_660_000L
    }
}
