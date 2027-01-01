package app.smsorganizer.feature.inbox

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.ConversationSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * TC-UI-03 (docs/07 §3.12) and the inbox's three states.
 *
 * Robolectric rather than an emulator, so these run on every push. TC-UI-01 --
 * the screenshots -- is `InboxScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class InboxScreenTest {
    // The activity, not just a composition: `BackHandler` registers on the
    // activity's `OnBackPressedDispatcher`, and whether back is swallowed or
    // reaches the activity is exactly what TC-SEL-04 is about.
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a conversation shows who it is with, the last message and when`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithText("Sakura").assertExists()
        compose.onNodeWithText("See you at 7").assertExists()
        // The formatter's output, not a literal: which string "9:41 am" is
        // depends on the locale, and choosing the format is
        // ConversationTimestampTest's job. What matters here is that the row
        // shows it at all.
        compose.onNodeWithText(formatConversationTimestamp(SENT, NOW)).assertExists()
    }

    /**
     * TC-UI-03. The unread dot is the one thing in a row with no text, so it is
     * the one thing that needs a description for TalkBack to mention it at all.
     */
    @Test
    fun `an unread conversation is announced as unread`() {
        showInbox(InboxUiState(conversations = listOf(conversation(isRead = false)), isLoading = false))

        compose.onNodeWithContentDescription("Unread").assertExists()
    }

    @Test
    fun `a read conversation has no unread marker`() {
        showInbox(InboxUiState(conversations = listOf(conversation(isRead = true)), isLoading = false))

        compose.onAllNodesWithContentDescription("Unread").assertCountEquals(0)
    }

    @Test
    fun `a thread with no recipient left is shown as an unknown sender`() {
        showInbox(InboxUiState(conversations = listOf(conversation(displayName = "")), isLoading = false))

        compose.onNodeWithText("Unknown sender").assertExists()
    }

    @Test
    fun `tapping a conversation opens that thread`() {
        val opened = mutableListOf<Long>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { event -> opened += (event as InboxEvent.OpenConversation).threadId },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performClick()

        assertThat(opened).containsExactly(7L)
    }

    @Test
    fun `an inbox with no conversations says so`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.EMPTY).assertExists()
        compose.onNodeWithText("No messages yet").assertExists()
    }

    // ---- Tabs and the scan's progress (step 2.2b, FR-S2, TC-SCAN-02) ----

    @Test
    fun `the three tabs are offered, and the open one is selected`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), tab = Category.TRANSACTIONAL, isLoading = false))

        compose.onNodeWithTag(InboxTestTags.tab(Category.PERSONAL)).assertIsNotSelected()
        compose.onNodeWithTag(InboxTestTags.tab(Category.TRANSACTIONAL)).assertIsSelected()
        compose.onNodeWithTag(InboxTestTags.tab(Category.PROMOTIONAL)).assertIsNotSelected()
        compose.onNodeWithText("Personal").assertExists()
        compose.onNodeWithText("Transactions").assertExists()
        compose.onNodeWithText("Promotions").assertExists()
    }

    @Test
    fun `tapping a tab asks for that tab`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false), events::add)

        compose.onNodeWithTag(InboxTestTags.tab(Category.PROMOTIONAL)).performClick()

        assertThat(events).containsExactly(InboxEvent.SelectTab(Category.PROMOTIONAL))
    }

    @Test
    fun `a tab with unread conversations shows its own count, and one without shows none`() {
        showInbox(
            InboxUiState(
                conversations = listOf(conversation()),
                unreadByTab = mapOf(Category.TRANSACTIONAL to 3, Category.PROMOTIONAL to 12),
                isLoading = false,
            ),
        )

        compose
            .onNodeWithTag(
                InboxTestTags.tabBadge(Category.TRANSACTIONAL),
                useUnmergedTree = true,
            ).onChild()
            .assertTextEquals("3")
        compose
            .onNodeWithTag(
                InboxTestTags.tabBadge(Category.PROMOTIONAL),
                useUnmergedTree = true,
            ).onChild()
            .assertTextEquals("12")
        compose.onNodeWithTag(InboxTestTags.tabBadge(Category.PERSONAL), useUnmergedTree = true).assertDoesNotExist()
    }

    /**
     * The owner's rule for the tab bar: **the row scrolls, the labels are not
     * squeezed to fit**. Pinned in semantics because a screenshot is re-recorded
     * whenever it changes and so is a weak guard. A fixed three-way row at this
     * width wraps "Transactions"; the scrollable one measures each tab to its own
     * label.
     */
    @Test
    fun `every tab's label is whole and on one line, on a narrow screen`() {
        showNarrowInbox(
            InboxUiState(
                conversations = listOf(conversation()),
                unreadByTab = mapOf(Category.PERSONAL to 2, Category.TRANSACTIONAL to 14, Category.PROMOTIONAL to 120),
                isLoading = false,
            ),
            widthDp = 240,
        )

        listOf("Personal", "Transactions", "Promotions").forEach { name ->
            val label = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertThat(layouts.single().lineCount).isEqualTo(1)
            assertThat(layouts.single().isLineEllipsized(0)).isFalse()
            assertThat(
                layouts
                    .single()
                    .layoutInput.text.text,
            ).isEqualTo(name)
        }
    }

    // ---- Move to... (step 2.2c, FR-S5) ----

    private fun selectingState(
        canMove: Boolean = true,
        tab: Category = Category.TRANSACTIONAL,
        moved: MovedNotice? = null,
    ) = InboxUiState(
        conversations = listOf(conversation(threadId = 7)),
        tab = tab,
        selected = setOf(7L),
        canMoveSelection = canMove,
        moved = moved,
        isLoading = false,
    )

    /** TC-CONT-03: the inbox row's half of FR-M17 (step 2.43). */
    @Test
    fun `the selection menu adds an unsaved number to contacts and ends the selection`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(selectingState().copy(selectionContact = ContactTarget.Unsaved(NUMBER)), events::add)

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.OPEN_CONTACT).assertDoesNotExist()
        compose.onNodeWithTag(InboxTestTags.ADD_TO_CONTACTS).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(ContactsContract.Intents.Insert.ACTION)
        assertThat(started.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo(NUMBER)
        assertThat(events).containsExactly(InboxEvent.ClearSelection)
    }

    /** TC-CONT-03. */
    @Test
    fun `the selection menu opens a contact that already exists`() {
        showInbox(selectingState().copy(selectionContact = ContactTarget.Saved(LOOKUP_URI)))

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.ADD_TO_CONTACTS).assertDoesNotExist()
        compose.onNodeWithTag(InboxTestTags.OPEN_CONTACT).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(started.dataString).isEqualTo(LOOKUP_URI)
    }

    @Test
    fun `a selection with no contact to be about offers neither`() {
        showInbox(selectingState())

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).assertExists()
        compose.onNodeWithTag(InboxTestTags.ADD_TO_CONTACTS).assertDoesNotExist()
        compose.onNodeWithTag(InboxTestTags.OPEN_CONTACT).assertDoesNotExist()
    }

    @Test
    fun `a selection that can move offers Move to, with one entry per other tab`() {
        showInbox(selectingState(tab = Category.TRANSACTIONAL))

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.PERSONAL)).assertExists()
        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.PROMOTIONAL)).assertExists()
        // Not to the tab it is already in: a move there would only rewrite its labels.
        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.TRANSACTIONAL)).assertDoesNotExist()
    }

    @Test
    fun `choosing a target asks to move the selection there`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(selectingState(), events::add)

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.moveTarget(Category.PROMOTIONAL)).performClick()

        assertThat(events).containsExactly(InboxEvent.MoveSelected(Category.PROMOTIONAL))
    }

    @Test
    fun `a selection that cannot move does not offer Move to`() {
        showInbox(selectingState(canMove = false))

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()

        // Pin is still there -- it is the conversation's -- and the sender's group is not: for a
        // group, moving is "never", not "not yet".
        compose.onNodeWithTag(InboxTestTags.PIN_SELECTED).assertExists()
        Category.entries.forEach { compose.onNodeWithTag(InboxTestTags.moveTarget(it)).assertDoesNotExist() }
        compose.onNodeWithTag(InboxTestTags.DELETE_SELECTED).assertExists()
    }

    @Test
    fun `after a move the screen says where it went and offers to undo it`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            InboxUiState(
                conversations = listOf(conversation()),
                moved = MovedNotice(Category.PROMOTIONAL),
                isLoading = false,
            ),
            events::add,
        )

        compose.onNodeWithTag(InboxTestTags.MOVED_BAR).assertExists()
        compose.onNodeWithText("Moved to Promotions").assertExists()
        compose.onNodeWithTag(InboxTestTags.UNDO_MOVE).performClick()

        assertThat(events).containsExactly(InboxEvent.UndoMove)
    }

    @Test
    fun `with no move there is no offer`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), moved = null, isLoading = false))

        compose.onNodeWithTag(InboxTestTags.MOVED_BAR).assertDoesNotExist()
    }

    /**
     * The half of the owner's rule a picture cannot hold: **the row scrolls**. A
     * fixed `TabRow` has no scroll action and a scrollable one does, so this is
     * red the moment the squeezed layout comes back -- where a baseline is simply
     * re-recorded by whichever step next touches this screen, and a crushed row
     * becomes the new picture with nothing failing. (That a label is never
     * *shortened* is not something semantics can see: the node carries the full
     * string whether or not its pixels are clipped. That half is the baseline's.)
     */
    @Test
    fun `the tab row scrolls, which a fixed row does not`() {
        showNarrowInbox(
            InboxUiState(conversations = listOf(conversation()), isLoading = false),
            widthDp = 200,
        )

        val inTheRow = hasTestTag(InboxTestTags.TAB_ROW) or hasAnyAncestor(hasTestTag(InboxTestTags.TAB_ROW))

        assertThat(compose.onAllNodes(hasScrollAction() and inTheRow).fetchSemanticsNodes()).isNotEmpty()
    }

    /** The count sits **beside** the label, inside the tab, and not over its last letter. */
    @Test
    fun `a tab's count sits beside its label and does not cover it`() {
        showNarrowInbox(
            InboxUiState(
                conversations = listOf(conversation()),
                unreadByTab = mapOf(Category.TRANSACTIONAL to 14),
                isLoading = false,
            ),
            widthDp = 400,
        )

        val label = compose.onNodeWithText("Transactions", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val badge =
            compose
                .onNodeWithTag(InboxTestTags.tabBadge(Category.TRANSACTIONAL), useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot

        assertThat(badge.left).isAtLeast(label.right)
    }

    /** A tab off the edge is reached by scrolling the row, and a tap there selects it. */
    @Test
    fun `a tab off the edge is reached by scrolling the row, and tapping it selects it`() {
        val events = mutableListOf<InboxEvent>()
        showNarrowInbox(
            InboxUiState(conversations = listOf(conversation()), isLoading = false),
            widthDp = 200,
            fontScale = 2f,
            onEvent = events::add,
        )

        compose.onNodeWithTag(InboxTestTags.tab(Category.PROMOTIONAL)).performScrollTo().performClick()

        assertThat(events).containsExactly(InboxEvent.SelectTab(Category.PROMOTIONAL))
    }

    /** One phrase for TalkBack: the name and the count, not a name and then a bare number. */
    @Test
    fun `a tab with unread conversations announces its name and its count together`() {
        showInbox(
            InboxUiState(
                conversations = listOf(conversation()),
                unreadByTab = mapOf(Category.TRANSACTIONAL to 3),
                isLoading = false,
            ),
        )

        compose.onNodeWithContentDescription("Transactions, 3 unread").assertExists()
        compose.onNodeWithContentDescription("Personal").assertExists()
    }

    @Test
    fun `an empty tab says so by name, while another tab has messages`() {
        showInbox(
            InboxUiState(
                conversations = emptyList(),
                tab = Category.PROMOTIONAL,
                hasAnyConversation = true,
                isLoading = false,
            ),
        )

        compose.onNodeWithTag(InboxTestTags.EMPTY_TAB).assertExists()
        compose.onNodeWithText("Nothing in Promotions yet").assertExists()
        compose.onNodeWithTag(InboxTestTags.EMPTY).assertDoesNotExist()
    }

    @Test
    fun `while the scan runs the screen shows how far it has got`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation()), scan = ScanProgress(500, 10_000), isLoading = false),
        )

        compose.onNodeWithTag(InboxTestTags.SCAN_PROGRESS).assertExists()
        compose.onNodeWithText("Sorting your messages: 500 of 10000").assertExists()
    }

    @Test
    fun `a scan that has not reported yet is shown without numbers`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), scan = ScanProgress(0, 0), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.SCAN_PROGRESS).assertExists()
        compose.onNodeWithText("Sorting your messages").assertExists()
    }

    @Test
    fun `with no scan there is no progress bar`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), scan = null, isLoading = false))

        compose.onNodeWithTag(InboxTestTags.SCAN_PROGRESS).assertDoesNotExist()
    }

    @Test
    fun `a loading inbox offers no tabs`() {
        showInbox(InboxUiState(isLoading = true))

        compose.onNodeWithTag(InboxTestTags.TAB_ROW).assertDoesNotExist()
    }

    /** Loading is not the same as empty, and must not claim there are no messages. */
    @Test
    fun `a loading inbox shows progress rather than an empty state`() {
        showInbox(InboxUiState(isLoading = true))

        compose.onNodeWithTag(InboxTestTags.LOADING).assertExists()
        compose.onAllNodesWithContentDescription("No messages yet").assertCountEquals(0)
    }

    /**
     * The only way into the new-message screen from inside the app (FR-M8,
     * step 1.4e); the other way in is a `SENDTO` from another app.
     */
    @Test
    fun `tapping the button asks for a new message`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false)) { events += it }

        compose.onNodeWithTag(InboxTestTags.COMPOSE).performClick()

        assertThat(events).containsExactly(InboxEvent.ComposeNew)
    }

    /**
     * An inbox with nothing in it is exactly where a user wants to start their
     * first message, so the button is drawn there too.
     */
    @Test
    fun `an empty inbox still offers a new message`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.COMPOSE).assertExists()
    }

    /** NFR-7: an icon with no words of its own. */
    @Test
    fun `the new-message button is reachable by name`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithContentDescription("New message").assertExists()
    }

    /**
     * The provider's `snippet` is the last message's text, and an image MMS
     * usually has none (docs/04 §2), so a row that drew it as it comes would
     * have a blank second line -- which reads as a row that failed to load
     * rather than as a picture (step 1.5b).
     */
    @Test
    fun `a conversation whose last message has no text says there is an attachment`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation(snippet = "")), isLoading = false),
        )

        compose.onNodeWithText("Attachment").assertExists()
    }

    @Test
    fun `a conversation with text shows the text and no placeholder`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithText("See you at 7").assertExists()
        compose.onAllNodesWithText("Attachment").assertCountEquals(0)
    }

    @Test
    fun `tapping search opens the search screen`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false), onEvent = { events += it })

        compose.onNodeWithTag(InboxTestTags.SEARCH).performClick()

        assertThat(events).containsExactly(InboxEvent.Search)
    }

    /** TC-UI-03: the magnifying glass has no words of its own. */
    @Test
    fun `the search button is described for a screen reader`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithContentDescription("Search").assertExists()
    }

    @Test
    fun `search is offered on an inbox with nothing in it`() {
        showInbox(InboxUiState(isLoading = false))

        // The empty state is a phone whose messages this app cannot see yet,
        // not a phone with no messages: hiding search there hides it exactly
        // where somebody might go looking for one.
        compose.onNodeWithTag(InboxTestTags.SEARCH).assertExists()
    }

    /**
     * FR-M12's way back: the Blocked folder is the only place a block can be
     * undone while there is no app database (docs/06 §1.6), so the inbox has to
     * offer a way in.
     */
    @Test
    fun `the overflow opens the Blocked folder`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { event -> events += event },
        )

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.BLOCKED).performClick()

        assertThat(events).containsExactly(InboxEvent.OpenBlocked)
    }

    /** TC-UI-03: the overflow has no words of its own. */
    @Test
    fun `the overflow is announced to a screen reader`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithContentDescription("More options").assertExists()
    }

    @Test
    fun `the Blocked folder is reachable from an inbox with nothing in it`() {
        showInbox(InboxUiState(isLoading = false))

        // For the reason search is: an empty inbox is where somebody wonders
        // where their messages went, and a sender they blocked is one answer.
        compose.onNodeWithTag(InboxTestTags.MENU).assertExists()
    }

    // ---- Deleting, with undo (steps 1.6c and 1.7d, TC-DEL-01, TC-SEL-01) ----

    @Test
    fun `a long press on a conversation selects it`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }

        // Step 1.7d replaced a one-item long-press menu with this: a long press
        // cannot mean both "open a menu" and "start a selection", and Delete is
        // on the selection bar now.
        assertThat(events).containsExactly(InboxEvent.ToggleSelection(threadId = 7))
    }

    @Test
    fun `nothing is offered until it is asked for`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        // An ordinary tap opens the thread. A Delete sitting on every row is a
        // destructive action one mis-tap away, which docs/10 §5 answers with
        // undo and not with a dialogue -- but it still has to be asked for.
        compose.onAllNodesWithTag(InboxTestTags.SELECTION_BAR).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.DELETE_SELECTED).assertCountEquals(0)
    }

    @Test
    fun `a selection replaces the inbox's own bar`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
        )

        compose.onNodeWithTag(InboxTestTags.SELECTION_BAR).assertExists()
        compose.onNodeWithText("1 selected").assertExists()
        // Two bars and never both: the search and overflow of the ordinary bar
        // would offer a thread-less action over a live selection.
        compose.onAllNodesWithTag(InboxTestTags.SEARCH).assertCountEquals(0)
    }

    @Test
    fun `the bar counts what is selected`() {
        showInbox(
            InboxUiState(
                conversations = listOf(conversation(), conversation(threadId = 8)),
                isLoading = false,
                selected = setOf(7L, 8L),
            ),
        )

        compose.onNodeWithText("2 selected").assertExists()
    }

    @Test
    fun `a selected row says so, and not only in colour`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
        )

        // TC-UI-03: a tint is invisible to a screen reader, and to anyone who
        // cannot tell two greys apart.
        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).assertIsSelected()
    }

    @Test
    fun `a tap while selecting adds to the selection instead of opening the thread`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state =
                InboxUiState(
                    conversations = listOf(conversation(), conversation(threadId = 8)),
                    isLoading = false,
                    selected = setOf(7L),
                ),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 8)).performClick()

        // Three rows is three taps after the first long press, not three long
        // presses -- and crucially the thread does not open underneath them.
        assertThat(events).containsExactly(InboxEvent.ToggleSelection(threadId = 8))
    }

    @Test
    fun `the menu offers Mark unread beside Mark read`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MARK_SELECTED_UNREAD).performClick()

        assertThat(events).containsExactly(InboxEvent.MarkSelectedUnread)
    }

    @Test
    fun `the bar offers delete and mark read, and leaving`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MARK_SELECTED_READ).performClick()
        compose.onNodeWithTag(InboxTestTags.DELETE_SELECTED).performClick()
        compose.onNodeWithTag(InboxTestTags.CLEAR_SELECTION).performClick()

        assertThat(events)
            .containsExactly(
                InboxEvent.MarkSelectedRead,
                InboxEvent.DeleteSelected,
                InboxEvent.ClearSelection,
            ).inOrder()
    }

    /**
     * **TC-SEL-04**, the inbox's half. The pair below is what pins
     * `BackHandler(enabled = state.isSelecting)`: the first case still passes
     * with the handler always enabled, the second still passes with it never
     * enabled.
     */
    @Test
    fun `back leaves the selection rather than the inbox`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
            onEvent = { events += it },
        )

        pressBack()

        assertThat(events).containsExactly(InboxEvent.ClearSelection)
        assertThat(compose.activity.isFinishing).isFalse()
    }

    @Test
    fun `back with nothing selected is left to the system`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { events += it },
        )

        pressBack()

        // The inbox is the start destination, so back out of it leaves the app.
        assertThat(events).isEmpty()
        assertThat(compose.activity.isFinishing).isTrue()
    }

    private fun pressBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `the bar offers nothing that phase 1 cannot do`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation()), isLoading = false, selected = setOf(7L)),
        )

        // Archive is FR-M15 and arrives in 2.5, so there is nothing to archive
        // into; forwarding is singular by requirement and has no use case at
        // all (ADR-0011). An action drawn for neither would be a button that
        // does nothing.
        compose.onAllNodesWithText("Archive").assertCountEquals(0)
        compose.onAllNodesWithText("Forward").assertCountEquals(0)
    }

    @Test
    fun `mark everything read is in the overflow`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.MARK_EVERYTHING_READ).performClick()

        // TC-SEL-03's way in: it is about every thread and so belongs to no
        // selection, which is why it is not on the selection bar.
        assertThat(events).containsExactly(InboxEvent.MarkEverythingRead)
    }

    // ---- The way into Settings (step 1.8's screen, this step's door) ----

    /**
     * Step 1.8 built the Settings screen and registered its route, but nothing
     * in the app could reach it: `feature:inbox` was being rewritten here at the
     * same time, so the overflow item was left to whichever step landed second
     * (docs/06 §1.8). This is that item.
     *
     * This asserts the event and nothing further, which is as far as the inbox
     * can see. `InboxRoute`'s dispatch and the `navigate()` call behind it are
     * not covered by anything in this repository -- no test launches a
     * `NavHost` -- and that is true of all seven destinations, not just this
     * one (docs/07 §7.2 row 1.8-d).
     */
    @Test
    fun `the overflow opens Settings`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.SETTINGS).performClick()

        assertThat(events).containsExactly(InboxEvent.OpenSettings)
    }

    /**
     * The tag is how this test finds the item; the words are how a person does.
     * Asserting only the tag would pass on an item with no label at all.
     */
    @Test
    fun `Settings is offered by name, not only by tag`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()

        compose.onNodeWithText("Settings").assertExists()
    }

    @Test
    fun `a pending delete is on offer to undo`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false, pendingCount = 1))

        compose.onNodeWithTag(InboxTestTags.UNDO_BAR).assertExists()
        compose.onNodeWithText("Conversation deleted").assertExists()
        compose.onNodeWithText("Undo").assertExists()
    }

    @Test
    fun `a pending delete of several says how many`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false, pendingCount = 3))

        // One undo bar for the whole selection (TC-SEL-01), so it has to say
        // what the one Undo would bring back.
        compose.onNodeWithText("3 conversations deleted").assertExists()
        compose.onAllNodesWithText("Undo").assertCountEquals(1)
    }

    @Test
    fun `an inbox with nothing pending has no undo bar`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        // The bar is drawn from the pending delete and from nothing else, so
        // there is no second timer that could leave it up (step 1.6c).
        compose.onAllNodesWithText("Undo").assertCountEquals(0)
    }

    @Test
    fun `tapping Undo asks to keep the conversation`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(isLoading = false, pendingCount = 1),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.UNDO).performClick()

        assertThat(events).containsExactly(InboxEvent.UndoDelete)
    }

    // Step 1.7c's four cases for the contacts app *from a row* were here. They
    // went with the row's long-press menu in 1.7d: the long press now starts a
    // selection, and a long press cannot mean two things. FR-M17 is unchanged
    // and is covered where 1.7c also put it -- the thread's own sender
    // overflow, `ConversationContactsTest` (TC-CONT-01, TC-CONT-02). What is
    // gone is the inbox's shortcut to it, which docs/06 §1.7d records.

    /** The preview of a draft reads like something sent, so it says what it is (and so does a screen reader). */
    @Test
    fun `a row whose newest message is a draft says so`() {
        showInbox(InboxUiState(conversations = listOf(conversation().copy(isDraft = true)), isLoading = false))

        compose.onNodeWithText("Draft: See you at 7").assertExists()
    }

    @Test
    fun `a draft with no words is still a draft`() {
        val row = conversation(snippet = "").copy(isDraft = true)
        showInbox(InboxUiState(conversations = listOf(row), isLoading = false))

        compose.onNodeWithText("Draft: Attachment").assertExists()
    }

    private fun showInbox(
        state: InboxUiState,
        onEvent: (InboxEvent) -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            InboxScreen(state = state, onEvent = onEvent, now = NOW)
        }
    }

    /** The screen in a window of [widthDp] at [fontScale], for what only a narrow, large screen shows. */
    private fun showNarrowInbox(
        state: InboxUiState,
        widthDp: Int,
        fontScale: Float = 1f,
        onEvent: (InboxEvent) -> Unit = {},
    ) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            SmsOrganizerTheme {
                InboxScreen(state = state, onEvent = onEvent, now = NOW, modifier = Modifier.width(widthDp.dp))
            }
        }
    }

    private fun conversation(
        threadId: Long = 7,
        displayName: String = "Sakura",
        isRead: Boolean = true,
        snippet: String = "See you at 7",
        contactTarget: ContactTarget? = null,
    ) = ConversationSummary(
        threadId = threadId,
        displayName = displayName,
        snippet = snippet,
        timestamp = SENT,
        isRead = isRead,
        contactTarget = contactTarget,
    )

    private companion object {
        /** 4 December 2026, 17:00 UTC, and a message sent at 09:41 the same day. */
        const val NOW = 1_796_490_000_000L
        const val SENT = 1_796_463_660_000L

        const val NUMBER = "+919876500000"

        /**
         * A contact lookup uri in the shape the provider hands over. Synthetic
         * (CLAUDE.md), and a literal here rather than built with
         * `Contacts.getLookupUri`, because what this screen does with it is pass
         * it along untouched -- the *shape* is pinned where it is produced
         * (`PhoneLookupContactRepositoryTest`).
         */
        const val LOOKUP_URI = "content://com.android.contacts/contacts/lookup/0r7-4A94/11"
    }
}
