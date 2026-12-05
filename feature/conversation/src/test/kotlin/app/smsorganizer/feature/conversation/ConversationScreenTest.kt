package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.Sim
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

/**
 * The conversation screen's states and its accessibility contract. TC-UI-02 --
 * the screenshots -- is `ConversationScreenshotTest`.
 *
 * Every case pins the time zone to UTC. Day headings are the one thing on this
 * screen that depends on the zone: "Today" and "Yesterday" are decided by which
 * calendar day a timestamp falls in, so a test left on the host's zone would
 * pass in London and fail in Kolkata.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a message shows its text and the time it arrived`() {
        show(state(messages = listOf(received())))

        // Unmerged: a bubble replaces its children's semantics with one
        // description for TalkBack (see MessageBubble), so in the merged tree
        // the body and the time are not separate nodes. The unmerged tree is
        // what proves the Text composables really render them.
        compose.onNodeWithText("See you at 7", useUnmergedTree = true).assertExists()
        // The formatter's output rather than a literal: which string "9:41 am"
        // is depends on the locale, and that choice belongs to
        // ConversationItemsTest. What matters here is that the bubble shows it.
        compose.onNodeWithText(bubbleTime(TODAY_0941, UTC), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the title says who the conversation is with`() {
        show(state(title = "Sakura", messages = listOf(received())))

        compose.onNodeWithText("Sakura").assertExists()
    }

    @Test
    fun `a thread with nobody left to name is shown as an unknown sender`() {
        show(state(title = "", messages = listOf(received())))

        compose.onNodeWithText("Unknown sender").assertExists()
    }

    /**
     * TalkBack cannot see which side a bubble sits on, so the direction has to
     * be in words. This is the accessibility half of TC-UI-03 for this screen.
     */
    @Test
    fun `a received message is announced as received`() {
        show(state(messages = listOf(received())))

        compose.onNodeWithContentDescription("Received: See you at 7, ${bubbleTime(TODAY_0941, UTC)}").assertExists()
    }

    @Test
    fun `a sent message is announced as ours`() {
        show(state(messages = listOf(sent())))

        compose.onNodeWithContentDescription("You: On my way, ${bubbleTime(TODAY_1215, UTC)}").assertExists()
    }

    @Test
    fun `a failed send says so, in the bubble and out loud`() {
        show(state(messages = listOf(failed())))

        compose.onNodeWithText("Not sent", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("You: Call me, ${bubbleTime(TODAY_1232, UTC)}, Not sent")
            .assertExists()
    }

    @Test
    fun `messages from two days get a heading each`() {
        show(state(messages = listOf(received(timestamp = YESTERDAY_2010), sent())))

        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("Yesterday").assertExists()
    }

    /** One heading per day, not one per message. */
    @Test
    fun `messages from the same day share a single heading`() {
        show(state(messages = listOf(received(), sent(), failed())))

        compose.onAllNodesWithText("Today").assertCountEquals(1)
    }

    @Test
    fun `a day older than yesterday is given its date`() {
        show(state(messages = listOf(received(timestamp = OLDER_1105))))

        compose.onAllNodesWithText("Today").assertCountEquals(0)
        compose.onAllNodesWithText("Yesterday").assertCountEquals(0)
        // 28 November 2026, however this locale writes it.
        compose.onNodeWithText(dayDate(LocalDate.of(2026, 11, 28))).assertExists()
    }

    @Test
    fun `going back leaves the conversation`() {
        val backs = mutableListOf<Unit>()
        show(state(messages = listOf(received())), Events(onBack = { backs += Unit }))

        compose.onNodeWithTag(ConversationTestTags.BACK).performClick()

        assertThat(backs).hasSize(1)
    }

    @Test
    fun `an empty thread says so`() {
        show(state(messages = emptyList()))

        compose.onNodeWithTag(ConversationTestTags.EMPTY).assertExists()
        compose.onNodeWithText("No messages in this conversation").assertExists()
    }

    /** Loading is not empty, and must not claim the thread has no messages. */
    @Test
    fun `a loading thread shows progress rather than an empty state`() {
        show(ConversationUiState(isLoading = true))

        compose.onNodeWithTag(ConversationTestTags.LOADING).assertExists()
        compose.onAllNodesWithContentDescription("No messages in this conversation").assertCountEquals(0)
    }

    // --- The composer (FR-M3, step 1.4d) ---

    @Test
    fun `typing reaches the state rather than staying in the box`() {
        val typed = mutableListOf<String>()
        show(state(messages = listOf(received())), Events(onDraftChange = { typed += it }))

        compose.onNodeWithTag(ComposerTestTags.DRAFT).performTextInput("Hi")

        assertThat(typed).isNotEmpty()
    }

    @Test
    fun `the send button is disabled with nothing to send`() {
        show(state(messages = listOf(received()), draft = ""))

        compose.onNodeWithTag(ComposerTestTags.SEND).assertIsNotEnabled()
    }

    @Test
    fun `a typed draft enables the send button`() {
        show(state(messages = listOf(received()), draft = "On my way"))

        compose.onNodeWithTag(ComposerTestTags.SEND).assertIsEnabled()
    }

    @Test
    fun `pressing send asks for the message to be sent`() {
        val sends = mutableListOf<Unit>()
        show(state(messages = listOf(received()), draft = "On my way"), Events(onSend = { sends += Unit }))

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()

        assertThat(sends).hasSize(1)
    }

    // --- The SIM picker (FR-M4) ---

    /** One SIM is not a choice, and a control that does nothing is worse than none. */
    @Test
    fun `a single-SIM phone is shown no picker`() {
        show(state(messages = listOf(received()), sims = listOf(JIO)))

        compose.onAllNodesWithTag(ComposerTestTags.SIM_PICKER).assertCountEquals(0)
    }

    @Test
    fun `a dual-SIM phone is shown the SIM it will send on`() {
        show(
            state(
                messages = listOf(received()),
                sims = listOf(JIO, AIRTEL),
                sendingSubscriptionId = AIRTEL.subscriptionId,
            ),
        )

        compose.onNodeWithTag(ComposerTestTags.SIM_PICKER).assertExists()
        compose.onNodeWithText("Airtel", useUnmergedTree = true).assertExists()
    }

    /**
     * The button reads "Airtel", which says what it is showing and not what
     * tapping it does. TalkBack gets the words (NFR-7, TC-UI-03).
     */
    @Test
    fun `the picker says out loud that it chooses a SIM`() {
        show(
            state(
                messages = listOf(received()),
                sims = listOf(JIO, AIRTEL),
                sendingSubscriptionId = AIRTEL.subscriptionId,
            ),
        )

        compose.onNodeWithContentDescription("Choose a SIM").assertExists()
    }

    @Test
    fun `choosing the other SIM reports the subscription it would send on`() {
        val chosen = mutableListOf<Int>()
        show(
            state(
                messages = listOf(received()),
                sims = listOf(JIO, AIRTEL),
                sendingSubscriptionId = JIO.subscriptionId,
            ),
            Events(onSelectSim = { chosen += it }),
        )

        compose.onNodeWithTag(ComposerTestTags.SIM_PICKER).performClick()
        compose.onNodeWithTag(ComposerTestTags.simOption(AIRTEL.subscriptionId)).performClick()

        assertThat(chosen).containsExactly(AIRTEL.subscriptionId)
    }

    /** A SIM the platform did not name is still a SIM the user can pick. */
    @Test
    fun `a SIM with no name is offered by its slot, counted from one`() {
        show(
            state(
                messages = listOf(received()),
                sims = listOf(JIO, UNNAMED),
                sendingSubscriptionId = UNNAMED.subscriptionId,
            ),
        )

        compose.onNodeWithText("SIM 2", useUnmergedTree = true).assertExists()
    }

    // --- The SIM badge (FR-M4) ---

    @Test
    fun `on a dual-SIM phone a bubble says which SIM carried it`() {
        show(
            state(
                messages = listOf(received(subscriptionId = AIRTEL.subscriptionId)),
                sims = listOf(JIO, AIRTEL),
            ),
        )

        compose
            .onNodeWithContentDescription(
                "Received: See you at 7, ${bubbleTime(TODAY_0941, UTC)}, on Airtel",
            ).assertExists()
    }

    /** "SIM 1" under every message on a phone with one SIM tells the user nothing. */
    @Test
    fun `on a single-SIM phone no bubble carries a badge`() {
        show(
            state(
                messages = listOf(received(subscriptionId = JIO.subscriptionId)),
                sims = listOf(JIO),
            ),
        )

        compose
            .onNodeWithContentDescription("Received: See you at 7, ${bubbleTime(TODAY_0941, UTC)}")
            .assertExists()
    }

    // --- Delivery (TC-UI-02's third state, FR-M3) ---

    @Test
    fun `a delivered message says so, in the bubble and out loud`() {
        show(state(messages = listOf(delivered())))

        compose.onNodeWithText("Delivered", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("You: On my way, ${bubbleTime(TODAY_1215, UTC)}, Delivered")
            .assertExists()
    }

    /**
     * A report that says it never arrived is not a failed send: the message did
     * leave this phone, so there is nothing to retry, and saying "Not sent"
     * would be a lie (ADR-0008, `SendOutcome`).
     */
    @Test
    fun `a message that never arrived is not reported as never sent`() {
        show(state(messages = listOf(notDelivered())))

        compose.onNodeWithText("Not delivered", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("Not sent", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag(ConversationTestTags.retry(4)).assertCountEquals(0)
    }

    /**
     * `status` means nothing on a received row, and other SMS apps have been
     * seen to leave values in it. A delivery report on somebody else's message
     * is not a thing that exists.
     */
    @Test
    fun `a received message is never labelled delivered`() {
        show(state(messages = listOf(received().copy(delivery = DeliveryStatus.DELIVERED))))

        compose.onAllNodesWithText("Delivered", useUnmergedTree = true).assertCountEquals(0)
    }

    /** The row is in the outbox: written, handed over, nothing back yet. */
    @Test
    fun `a message still on its way says it is sending`() {
        show(state(messages = listOf(sending())))

        compose.onNodeWithText("Sending", useUnmergedTree = true).assertExists()
    }

    // --- Retry (step 1.4c's RetrySend) ---

    @Test
    fun `a failed message offers a Retry, and only a failed one does`() {
        show(state(messages = listOf(received(), sent(), failed())))

        compose.onNodeWithTag(ConversationTestTags.retry(3)).assertExists()
        compose.onAllNodesWithTag(ConversationTestTags.retry(1)).assertCountEquals(0)
        compose.onAllNodesWithTag(ConversationTestTags.retry(2)).assertCountEquals(0)
    }

    @Test
    fun `tapping Retry names the message to send again`() {
        val retried = mutableListOf<Long>()
        show(state(messages = listOf(failed())), Events(onRetry = { retried += it }))

        compose.onNodeWithTag(ConversationTestTags.retry(3)).performClick()

        assertThat(retried).containsExactly(3L)
    }

    /**
     * The Retry is a control, not part of the message, so it stays its own
     * semantics node -- the bubble's `clearAndSetSemantics` would otherwise
     * swallow it and leave a screen reader with no way to reach it (NFR-7).
     */
    @Test
    fun `the Retry is reachable by name`() {
        show(state(messages = listOf(failed())))

        compose.onNodeWithContentDescription("Retry").assertExists()
    }

    /**
     * The screen's events, so that a case can name the one it cares about and
     * ignore the other four. As a holder rather than five defaulted parameters
     * on [show], which is six arguments and the point at which detekt starts
     * asking for exactly this.
     */
    private class Events(
        val onBack: () -> Unit = {},
        val onDraftChange: (String) -> Unit = {},
        val onSelectSim: (Int) -> Unit = {},
        val onSend: () -> Unit = {},
        val onRetry: (Long) -> Unit = {},
    )

    private fun show(
        state: ConversationUiState,
        events: Events = Events(),
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = state,
                onBack = events.onBack,
                onDraftChange = events.onDraftChange,
                onSelectSim = events.onSelectSim,
                onSend = events.onSend,
                onRetry = events.onRetry,
                now = NOW,
                zone = UTC,
            )
        }
    }

    @Test
    fun `an SMS and an MMS that share an id are both drawn`() {
        show(
            state(
                messages =
                    listOf(
                        received(),
                        received().copy(kind = MessageKind.MMS, body = "look at this", timestamp = TODAY_1215),
                    ),
            ),
        )

        // The two tables both count `_id` from 1 (docs/04 §3), so one thread
        // really can hold an SMS 1 and an MMS 1. A `LazyColumn` throws on a
        // duplicate key, which is a crash on opening the thread rather than a
        // wrong pixel -- so the key has to carry the kind as well as the id.
        compose.onNodeWithText("See you at 7", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("look at this", useUnmergedTree = true).assertExists()
    }

    private fun state(
        title: String = "Sakura",
        messages: List<Message> = emptyList(),
        draft: String = "",
        sims: List<Sim> = emptyList(),
        sendingSubscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ) = ConversationUiState(
        title = title,
        messages = messages,
        isLoading = false,
        draft = draft,
        sims = sims,
        sendingSubscriptionId = sendingSubscriptionId,
    )

    private fun received(
        timestamp: Long = TODAY_0941,
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ) = message(id = 1, body = "See you at 7", timestamp = timestamp, box = MessageBox.INBOX)
        .copy(subscriptionId = subscriptionId)

    private fun sent() = message(id = 2, body = "On my way", timestamp = TODAY_1215, box = MessageBox.SENT)

    private fun failed() = message(id = 3, body = "Call me", timestamp = TODAY_1232, box = MessageBox.FAILED)

    private fun delivered() =
        message(id = 2, body = "On my way", timestamp = TODAY_1215, box = MessageBox.SENT)
            .copy(delivery = DeliveryStatus.DELIVERED)

    private fun notDelivered() =
        message(id = 4, body = "Are you there?", timestamp = TODAY_1232, box = MessageBox.SENT)
            .copy(delivery = DeliveryStatus.NOT_DELIVERED)

    private fun sending() = message(id = 5, body = "On my way", timestamp = TODAY_1215, box = MessageBox.OUTBOX)

    private fun message(
        id: Long,
        body: String,
        timestamp: Long,
        box: MessageBox,
    ) = Message(
        id = id,
        threadId = 7,
        address = "+919876500000",
        body = body,
        timestamp = timestamp,
        box = box,
        isRead = true,
    )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)

        /** A SIM the platform would not name, so the slot has to speak for it. */
        val UNNAMED = Sim(subscriptionId = 9, displayName = "", slotIndex = 1)

        /** 5 December 2026, 17:00 UTC, and messages earlier the same day. */
        const val NOW = 1_796_490_000_000L
        const val TODAY_0941 = 1_796_463_660_000L
        const val TODAY_1215 = 1_796_472_900_000L
        const val TODAY_1232 = 1_796_473_920_000L
        const val YESTERDAY_2010 = 1_796_415_000_000L
        const val OLDER_1105 = 1_795_863_900_000L
    }
}
