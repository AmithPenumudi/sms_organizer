package app.smsorganizer.feature.conversation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/**
 * Selecting messages inside a thread -- the screen's half of **TC-SEL-02**
 * (step 1.7d, FR-M18). What a selection then *does* is `MessageSelectionTest`;
 * this is the gestures, the two bars and the accessibility contract.
 *
 * [show] keeps the selection in a `mutableStateOf` and lets the screen's own
 * callbacks move it, so a case can long-press a bubble and then assert on what
 * is drawn. Faking the state transitions would test the test; the one thing
 * these cases are for is that the gesture reaches the callback and the callback
 * reaches the pixels.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationSelectionTest {
    // The activity, not just a composition: `BackHandler` registers on the
    // activity's `OnBackPressedDispatcher`, and whether back is swallowed or
    // reaches the activity is exactly what TC-SEL-04 is about.
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val deleted = mutableListOf<Set<MessageRef>>()
    private val markedRead = mutableListOf<Set<MessageRef>>()
    private val markedUnread = mutableListOf<Set<MessageRef>>()
    private var undone = 0

    @Test
    fun `a long press on a bubble starts a selection`() {
        show()

        longPress(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.SELECTION_BAR).assertIsDisplayed()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
    }

    /** The thread's own bar is replaced, not stacked on top of. */
    @Test
    fun `the thread's title gives way to the count`() {
        show()
        compose.onNodeWithText("Sakura").assertIsDisplayed()

        longPress(SMS_1)

        compose.onAllNodesWithText("Sakura").assertCountEquals(0)
    }

    @Test
    fun `a tap extends the selection once one is live`() {
        show()
        longPress(SMS_1)

        tap(SMS_2)

        compose.onNodeWithText("2 selected").assertIsDisplayed()
    }

    @Test
    fun `a tap on a selected message takes it back out`() {
        show()
        longPress(SMS_1)
        tap(SMS_2)

        tap(SMS_1)

        compose.onNodeWithText("1 selected").assertIsDisplayed()
    }

    /**
     * The last one out leaves selection mode: a bar reading "0 selected" with
     * a delete button on it would be a bar that can do nothing.
     */
    @Test
    fun `deselecting the last message ends selection mode`() {
        show()
        longPress(SMS_1)

        tap(SMS_1)

        compose.onAllNodesWithTag(ConversationTestTags.SELECTION_BAR).assertCountEquals(0)
        compose.onNodeWithText("Sakura").assertIsDisplayed()
    }

    /**
     * A long press cannot mean both "select" and "open the menu", so the menu
     * keeps the tap -- but only while nothing is selected (step 1.7d).
     *
     * Asserted on a menu *item* and not on `ConversationTestTags.MENU`, which
     * is the bar's own overflow and is on screen whenever that bar is: an
     * assertion about it would pass here however the gesture behaved.
     */
    @Test
    fun `a tap outside selection mode still opens the message's menu`() {
        show()

        tap(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.copy(SMS_1.kind, SMS_1.id)).assertIsDisplayed()
        compose.onAllNodesWithTag(ConversationTestTags.SELECTION_BAR).assertCountEquals(0)
    }

    @Test
    fun `a tap inside selection mode does not open the menu`() {
        show()
        longPress(SMS_1)

        tap(SMS_2)

        compose.onAllNodesWithTag(ConversationTestTags.copy(SMS_2.kind, SMS_2.id)).assertCountEquals(0)
    }

    @Test
    fun `leaving the selection brings the thread's own bar back`() {
        show()
        longPress(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.CLEAR_SELECTION).performClick()

        compose.onAllNodesWithTag(ConversationTestTags.SELECTION_BAR).assertCountEquals(0)
        compose.onNodeWithText("Sakura").assertIsDisplayed()
    }

    @Test
    fun `delete takes exactly what was selected`() {
        show()
        longPress(SMS_1)
        tap(MMS_1)

        compose.onNodeWithTag(ConversationTestTags.DELETE_SELECTED).performClick()

        assertThat(deleted.single()).containsExactly(SMS_1.ref(), MMS_1.ref())
    }

    @Test
    fun `mark read takes exactly what was selected`() {
        show()
        longPress(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.MARK_SELECTED_READ).performClick()

        assertThat(markedRead.single()).containsExactly(SMS_1.ref())
    }

    @Test
    fun `mark unread takes exactly what was selected, and is not mark read`() {
        show()
        longPress(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.MARK_SELECTED_UNREAD).performClick()

        assertThat(markedUnread.single()).containsExactly(SMS_1.ref())
        assertThat(markedRead).isEmpty()
    }

    /**
     * Forwarding is one message at a time (ADR-0011, FR-M18 is singular about
     * it) and archiving a message is not a thing this app does at all --
     * FR-M15 archives a conversation and is phase 2.5. An assertion rather
     * than a comment, so the bar cannot quietly grow either one.
     */
    @Test
    fun `the selection bar offers neither forwarding nor archiving`() {
        show()
        longPress(SMS_1)

        compose.onAllNodesWithText("Forward").assertCountEquals(0)
        compose.onAllNodesWithText("Archive").assertCountEquals(0)
    }

    /** What a screen reader has to be able to say about a tinted row. */
    @Test
    fun `a selected message says it is selected`() {
        show()

        longPress(SMS_1)

        compose.onNodeWithTag(ConversationTestTags.actions(SMS_1.kind, SMS_1.id)).assertIsSelected()
        compose.onNodeWithTag(ConversationTestTags.actions(SMS_2.kind, SMS_2.id)).assertIsNotSelected()
    }

    @Test
    fun `the undo bar counts what is waiting and its button undoes`() {
        show(pending = setOf(SMS_1.ref(), SMS_2.ref()))

        compose.onNodeWithText("2 messages deleted").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.UNDO).performClick()

        assertThat(undone).isEqualTo(1)
    }

    @Test
    fun `no undo bar when nothing is waiting`() {
        show()

        compose.onAllNodesWithTag(ConversationTestTags.UNDO_BAR).assertCountEquals(0)
    }

    /**
     * **TC-SEL-04.** Back is the way out of a selection, and the only thing
     * that makes it so is `BackHandler(enabled = state.isSelecting)`.
     *
     * Paired with the case below on purpose. This one still passes if the
     * handler is enabled unconditionally and that one still passes if it is
     * never enabled, so neither is evidence on its own -- it is the pair that
     * pins the condition. Both read `isFinishing`, because "deselects rather
     * than leaving the screen" is a claim about the activity and not about the
     * bar: a screen that cleared the selection *and* closed would satisfy any
     * assertion made only on what is drawn.
     */
    @Test
    fun `back leaves the selection rather than the thread`() {
        show()
        longPress(SMS_1)

        pressBack()

        compose.onAllNodesWithTag(ConversationTestTags.SELECTION_BAR).assertCountEquals(0)
        compose.onNodeWithText("Sakura").assertIsDisplayed()
        assertThat(compose.activity.isFinishing).isFalse()
    }

    @Test
    fun `back with nothing selected is left to the navigator`() {
        show()

        pressBack()

        // Nothing is swallowing it, so the thread closes the way back closes
        // every other screen. A handler left always-enabled would strand the
        // user in the thread.
        assertThat(compose.activity.isFinishing).isTrue()
    }

    private fun pressBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun longPress(message: Message) =
        compose
            .onNodeWithTag(ConversationTestTags.actions(message.kind, message.id))
            .performTouchInput { longClick() }

    private fun tap(message: Message) =
        compose
            .onNodeWithTag(ConversationTestTags.actions(message.kind, message.id))
            .performClick()

    private fun Message.ref() = MessageRef(id, kind)

    private fun show(pending: Set<MessageRef> = emptySet()) =
        compose.setContent {
            var selected: Set<MessageRef> by remember { mutableStateOf(emptySet()) }

            SmsOrganizerTheme {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "Sakura",
                            messages = listOf(SMS_1, SMS_2, MMS_1),
                            isLoading = false,
                            selected = selected,
                            pendingCount = pending.size,
                        ),
                    onBack = {},
                    onDraftChange = {},
                    onSelectSim = {},
                    onSend = {},
                    onRetry = {},
                    onDownload = {},
                    onBlockSender = {},
                    onForward = {},
                    onToggleSelection = { ref ->
                        selected = if (ref in selected) selected - ref else selected + ref
                    },
                    onClearSelection = { selected = emptySet() },
                    onDeleteSelected = {
                        deleted += selected
                        selected = emptySet()
                    },
                    onMarkSelectedRead = {
                        markedRead += selected
                        selected = emptySet()
                    },
                    onMarkSelectedUnread = {
                        markedUnread += selected
                        selected = emptySet()
                    },
                    onUndoDelete = { undone++ },
                    now = NOW,
                    zone = ZoneId.of("UTC"),
                )
            }
        }

    private companion object {
        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L
        const val SENT = 1_796_463_660_000L

        val SMS_1 =
            Message(
                id = 1,
                threadId = 7,
                address = "+919876500000",
                body = "See you at 7",
                timestamp = SENT,
                box = MessageBox.INBOX,
                isRead = false,
            )
        val SMS_2 = SMS_1.copy(id = 2, body = "On my way", box = MessageBox.SENT)
        val MMS_1 = SMS_1.copy(id = 1, kind = MessageKind.MMS, body = "Here it is")
    }
}
