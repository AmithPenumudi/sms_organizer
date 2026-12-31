package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Sim
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.test.FakeImageLoaderEngine
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    /**
     * Every image request answered with one flat rectangle of a known size.
     *
     * Without this, nothing answers a `content://mms/part/...` on the JVM and
     * every picture measures zero by zero -- which would make a test of how big
     * a picture is allowed to be pass whatever the code said.
     */
    @OptIn(DelicateCoilApi::class)
    @Before
    fun serveATallPhotoForEveryRequest() {
        val engine =
            FakeImageLoaderEngine
                .Builder()
                .default(ColorImage(color = PHOTO_COLOUR, width = PHOTO_WIDTH, height = PHOTO_HEIGHT))
                .build()
        SingletonImageLoader.setUnsafe(
            ImageLoader
                .Builder(RuntimeEnvironment.getApplication())
                .components { add(engine) }
                .build(),
        )
    }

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

    @Test
    fun `a message still at the carrier says so, with how big it is`() {
        show(state(messages = listOf(waiting())))

        // The size is the carrier's own figure, and it is on screen so that
        // spending mobile data is the user's choice (step 1.5d-ii).
        compose.onNodeWithText("Not downloaded \u00b7 240 kB", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ConversationTestTags.download(WAITING_ROW)).assertExists()
    }

    @Test
    fun `tapping the button asks for that message and no other`() {
        val asked = mutableListOf<Long>()
        show(
            state(messages = listOf(received(), waiting())),
            Events(onDownload = { asked += it }),
        )

        compose.onNodeWithTag(ConversationTestTags.download(WAITING_ROW)).performClick()

        assertThat(asked).containsExactly(WAITING_ROW)
    }

    @Test
    fun `a fetch that failed offers to try again`() {
        show(state(messages = listOf(waiting(failed = true))))

        compose.onNodeWithText("Download failed \u00b7 240 kB", useUnmergedTree = true).assertExists()
        // A different word on the button: "Download" on a message nobody has
        // tried to fetch, "Try again" once one attempt has come back refused.
        compose.onNodeWithText("Try again").assertExists()
    }

    @Test
    fun `a message the carrier no longer holds offers nothing`() {
        show(state(messages = listOf(waiting(expiresAt = NOW - 1))))

        // Past `exp` there is nothing to fetch, so there is no button: one that
        // cannot work is worse than none (step 1.5d-ii).
        compose.onNodeWithText("No longer available", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag(ConversationTestTags.download(WAITING_ROW)).assertCountEquals(0)
    }

    @Test
    fun `an expired message that also failed says it is gone, not that it failed`() {
        show(state(messages = listOf(waiting(failed = true, expiresAt = NOW - 1))))

        // Both are true and only one is useful: what the last attempt did stops
        // mattering once the message is no longer there to attempt.
        compose.onNodeWithText("No longer available", useUnmergedTree = true).assertExists()
        compose
            .onAllNodesWithText("Download failed \u00b7 240 kB", useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun `a carrier that said nothing about the size says nothing about the size`() {
        show(state(messages = listOf(waiting(sizeBytes = 0))))

        // The words alone, with no dot and no figure. 0 in `m_size` is the
        // carrier not saying (docs/04 Section 2), and "Not downloaded \u00b7 0 B"
        // would read as a message with nothing in it -- which is a different
        // thing from one whose size nobody mentioned.
        compose.onNodeWithText("Not downloaded", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a message that arrived has no button on it`() {
        show(state(messages = listOf(imageMms())))

        compose.onAllNodesWithTag(ConversationTestTags.download(1)).assertCountEquals(0)
    }

    @Test
    fun `a waiting message reads out as one line, waiting included`() {
        show(state(messages = listOf(waiting())))

        // A waiting message has no picture and no words, so without this the
        // bubble would read out as a time and nothing else (NFR-7). The button
        // is a node of its own, as the Retry is.
        compose
            .onNodeWithContentDescription(
                "Received: Not downloaded \u00b7 240 kB, ${bubbleTime(TODAY_1215, UTC)}",
            ).assertExists()
        compose.onNodeWithText("Download").assertExists()
    }

    /**
     * FR-M12 from the thread: the way a user actually blocks somebody. Behind
     * the overflow and not an icon, because one stray tap on a bar would
     * otherwise hide every message a sender ever sends.
     */
    @Test
    fun `blocking the sender is offered in the overflow and reported once`() {
        val blocked = mutableListOf<Unit>()
        show(
            state(messages = listOf(received())),
            events = Events(onBlockSender = { blocked += Unit }),
        )

        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).performClick()

        assertThat(blocked).hasSize(1)
    }

    /** TC-UI-03: the overflow has no words of its own. */
    @Test
    fun `the overflow is announced to a screen reader`() {
        show(state(messages = listOf(received())))

        compose.onNodeWithContentDescription("More options").assertExists()
    }

    /**
     * Blocking "the sender" of a thread more than one person has sent to would
     * have to ask which of them, and this step builds no picker: the menu is not
     * offered rather than offered and refused.
     */
    @Test
    fun `a group thread offers no block`() {
        show(
            state(
                messages = listOf(received(), received().copy(id = 2, address = "+919876500001")),
            ).copy(senderNames = mapOf("+919876500000" to "Sakura", "+919876500001" to "Ravi")),
        )

        compose.onAllNodesWithTag(ConversationTestTags.MENU).assertCountEquals(0)
    }

    /** Nothing in an empty thread to block: there is no address in it. */
    @Test
    fun `an empty thread offers no block`() {
        show(state(messages = emptyList()))

        compose.onAllNodesWithTag(ConversationTestTags.MENU).assertCountEquals(0)
    }

    /**
     * The screen's events, so that a case can name the one it cares about and
     * ignore the others. As a holder rather than defaulted parameters on
     * [show], which is seven arguments and the point at which detekt starts
     * asking for exactly this -- and then counts the holder's own constructor,
     * which is why the rule is suppressed on the thing it asked for. The size
     * is the screen's event count and nothing else.
     */
    @Suppress("LongParameterList")
    private class Events(
        val onBack: () -> Unit = {},
        val onDraftChange: (String) -> Unit = {},
        val onSelectSim: (Int) -> Unit = {},
        val onSend: () -> Unit = {},
        val onRetry: (Long) -> Unit = {},
        val onDownload: (Long) -> Unit = {},
        val onBlockSender: () -> Unit = {},
        val onForward: (Message) -> Unit = {},
        val onToggleSelection: (MessageRef) -> Unit = {},
        val onClearSelection: () -> Unit = {},
        val onDeleteSelected: () -> Unit = {},
        val onMarkSelectedRead: () -> Unit = {},
        val onUndoDelete: () -> Unit = {},
    )

    private fun show(
        state: ConversationUiState,
        events: Events = Events(),
        openAt: MessageRef? = null,
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = state,
                onBack = events.onBack,
                onDraftChange = events.onDraftChange,
                onSelectSim = events.onSelectSim,
                onSend = events.onSend,
                onRetry = events.onRetry,
                onDownload = events.onDownload,
                onBlockSender = events.onBlockSender,
                onForward = events.onForward,
                onToggleSelection = events.onToggleSelection,
                onClearSelection = events.onClearSelection,
                onDeleteSelected = events.onDeleteSelected,
                onMarkSelectedRead = events.onMarkSelectedRead,
                onUndoDelete = events.onUndoDelete,
                openAt = openAt,
                now = NOW,
                zone = UTC,
            )
        }
    }

    /**
     * A thread long enough that its first message and its last cannot be on
     * screen together, which is what makes "opened at" mean anything.
     */
    private fun longThread() =
        state(
            messages =
                List(THREAD_LENGTH) { index ->
                    message(
                        id = index + 1L,
                        body = "message number ${index + 1}",
                        timestamp = TODAY_0941 + index * 1_000L,
                        box = MessageBox.INBOX,
                    )
                },
        )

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

    /**
     * And the same two have to be addressable one at a time: a tag that is only
     * the id matches both, so every test that reaches for a bubble -- and the
     * Retry inside it -- would be acting on whichever came first.
     */
    @Test
    fun `an SMS and an MMS that share an id are two different bubbles`() {
        show(
            state(
                messages =
                    listOf(
                        received(),
                        received().copy(kind = MessageKind.MMS, body = "look at this", timestamp = TODAY_1215),
                    ),
            ),
        )

        compose.onNodeWithTag(ConversationTestTags.bubble(MessageKind.SMS, 1)).assertExists()
        compose.onNodeWithTag(ConversationTestTags.bubble(MessageKind.MMS, 1)).assertExists()
    }

    @Test
    fun `an image attachment is drawn from its part uri`() {
        show(state(messages = listOf(imageMms())))

        compose
            .onNodeWithTag(ConversationTestTags.attachment(PART_URI), useUnmergedTree = true)
            .assertExists()
    }

    /**
     * A phone photo is portrait and three times as tall as a bubble of text.
     * Left alone it fills the screen, and the message under it -- often the
     * reply it is an answer to -- is pushed off the bottom.
     *
     * The width is asserted as well as the height: 900 by 1200 capped to 240 dp
     * tall is 180 dp wide, and anything else means the picture was stretched to
     * the bubble instead of fitted inside it, which puts bands of empty bubble
     * down both sides of every portrait photo.
     */
    @Test
    fun `a tall photo is capped, and keeps its shape`() {
        show(state(messages = listOf(imageMms())))

        compose
            .onNodeWithTag(ConversationTestTags.attachment(PART_URI), useUnmergedTree = true)
            .assertHeightIsEqualTo(240.dp)
            .assertWidthIsEqualTo(180.dp)
    }

    /**
     * An image MMS usually has no text at all, and `clearAndSetSemantics` means
     * the image cannot speak for itself: without this the bubble reads out as a
     * sender, a comma and a time, with no hint that there is a picture in it
     * (NFR-7).
     */
    @Test
    fun `an image MMS with no text is announced as a photo`() {
        show(state(messages = listOf(imageMms())))

        compose
            .onNodeWithContentDescription("Received: Photo, ${bubbleTime(TODAY_1215, UTC)}")
            .assertExists()
    }

    @Test
    fun `a caption is read out after the photo it belongs to`() {
        show(state(messages = listOf(imageMms().copy(body = "look at this"))))

        compose
            .onNodeWithContentDescription(
                "Received: Photo, look at this, ${bubbleTime(TODAY_1215, UTC)}",
            ).assertExists()
    }

    @Test
    fun `two photos are counted`() {
        show(
            state(
                messages =
                    listOf(
                        imageMms().copy(
                            attachments =
                                listOf(
                                    Attachment(uri = PART_URI, contentType = "image/jpeg"),
                                    Attachment(uri = "content://mms/part/13", contentType = "image/png"),
                                ),
                        ),
                    ),
            ),
        )

        compose
            .onNodeWithContentDescription("Received: 2 photos, ${bubbleTime(TODAY_1215, UTC)}")
            .assertExists()
    }

    /**
     * A photo and a video together are "2 attachments", not "2 photos": the
     * count is of everything in the message, and the word has to be true of all
     * of it.
     */
    @Test
    fun `a message holding a photo and a video is not announced as two photos`() {
        show(
            state(
                messages =
                    listOf(
                        imageMms().copy(
                            attachments =
                                listOf(
                                    Attachment(uri = PART_URI, contentType = "image/jpeg"),
                                    Attachment(uri = "content://mms/part/13", contentType = "video/mp4"),
                                ),
                        ),
                    ),
            ),
        )

        compose
            .onNodeWithContentDescription("Received: 2 attachments, ${bubbleTime(TODAY_1215, UTC)}")
            .assertExists()
    }

    /**
     * A video or an audio clip is not drawn in phase 1 (docs/06 §1.5b). Saying
     * "Attachment" where the bubble would otherwise be blank is the difference
     * between a message that cannot be opened yet and a message that looks like
     * a bug.
     */
    @Test
    fun `an attachment that is not an image is named instead of drawn`() {
        show(
            state(
                messages =
                    listOf(
                        imageMms().copy(
                            attachments = listOf(Attachment(uri = PART_URI, contentType = "video/mp4")),
                        ),
                    ),
            ),
        )

        compose.onNodeWithText("Attachment", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("Received: Attachment, ${bubbleTime(TODAY_1215, UTC)}")
            .assertExists()
    }

    @Test
    fun `in a group thread a bubble says who sent it`() {
        // Not the thread's own title, which is also drawn on this screen: a
        // name that appears in both proves nothing about which of the two the
        // bubble is showing.
        show(state(messages = listOf(received())).copy(senderNames = mapOf("+919876500000" to "Ravi")))

        compose.onNodeWithText("Ravi", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("Ravi: See you at 7, ${bubbleTime(TODAY_0941, UTC)}")
            .assertExists()
    }

    @Test
    fun `in a one-to-one thread the title says who sent it and the bubble does not`() {
        show(state(messages = listOf(received())))

        compose
            .onNodeWithContentDescription("Received: See you at 7, ${bubbleTime(TODAY_0941, UTC)}")
            .assertExists()
    }

    /** Our own message in a group is still ours, not a message from us to us. */
    @Test
    fun `our own message in a group thread is announced as ours`() {
        show(state(messages = listOf(sent())).copy(senderNames = mapOf("+919876500000" to "Ravi")))

        compose
            .onNodeWithContentDescription("You: On my way, ${bubbleTime(TODAY_1215, UTC)}")
            .assertExists()
        compose.onAllNodesWithText("Ravi", useUnmergedTree = true).assertCountEquals(0)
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

    /** An image MMS as the provider hands one over: a part uri, and no text. */
    private fun imageMms() =
        message(id = 1, body = "", timestamp = TODAY_1215, box = MessageBox.INBOX)
            .copy(
                kind = MessageKind.MMS,
                attachments = listOf(Attachment(uri = PART_URI, contentType = "image/jpeg")),
            )

    private fun failed() = message(id = 3, body = "Call me", timestamp = TODAY_1232, box = MessageBox.FAILED)

    /**
     * A message the carrier has announced and nothing has fetched: no body, no
     * attachments, and everything known about it in [Message.waiting]
     * (step 1.5d-i).
     */
    private fun waiting(
        failed: Boolean = false,
        expiresAt: Long? = NOW + 86_400_000L,
        sizeBytes: Long = 240_000,
    ) = message(id = WAITING_ROW, body = "", timestamp = TODAY_1215, box = MessageBox.INBOX)
        .copy(
            kind = MessageKind.MMS,
            waiting = MmsWaiting(failed = failed, sizeBytes = sizeBytes, expiresAt = expiresAt),
        )

    private fun delivered() =
        message(id = 2, body = "On my way", timestamp = TODAY_1215, box = MessageBox.SENT)
            .copy(delivery = DeliveryStatus.DELIVERED)

    private fun notDelivered() =
        message(id = 4, body = "Are you there?", timestamp = TODAY_1232, box = MessageBox.SENT)
            .copy(delivery = DeliveryStatus.NOT_DELIVERED)

    private fun sending() = message(id = 5, body = "On my way", timestamp = NOW - 60_000, box = MessageBox.OUTBOX)

    /**
     * TC-SRCH-01, the half after the tap: the thread opens at what was tapped.
     *
     * `useUnmergedTree`, because a bubble clears its own semantics and speaks
     * as one node for TalkBack (step 1.5d-ii): the words are still there, under
     * the description, and the unmerged tree is where they are.
     */
    @Test
    fun `a thread opened at a message shows that message`() {
        show(longThread(), openAt = MessageRef(id = 3, kind = MessageKind.SMS))

        compose.onNodeWithText("message number 3", useUnmergedTree = true).assertExists()
        // The other half of the statement, and the half that makes it one: a
        // `LazyColumn` composes the rows around where it is sitting and no
        // others, so the newest message fifty-odd rows further down not
        // existing at all is what says the list is at the third message rather
        // than at the bottom.
        compose.onAllNodesWithText("message number $THREAD_LENGTH", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a thread opened at a photo does not open at the text message sharing its id`() {
        val thread = longThread()
        val photo =
            message(
                id = 3,
                body = "message number 58",
                timestamp = TODAY_0941 + 57 * 1_000L,
                box = MessageBox.INBOX,
            ).copy(kind = MessageKind.MMS)
        show(
            thread.copy(messages = thread.messages.dropLast(3) + photo),
            openAt = MessageRef(id = 3, kind = MessageKind.MMS),
        )

        // Both tables count `_id` from 1 (docs/04 §3): the third message in
        // this thread is an SMS 3, and matching on the id alone would scroll
        // fifty-five rows away from the photo the user tapped.
        compose.onNodeWithText("message number 58", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("message number 3", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a thread reached any other way opens at its newest message`() {
        show(longThread())

        compose.onNodeWithText("message number $THREAD_LENGTH", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("message number 3", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a thread opened at a message that is no longer there opens at the newest`() {
        // A result tapped after the message was deleted, or one belonging to
        // another thread. Opening at nothing would leave an empty screen under
        // a full list.
        show(longThread(), openAt = MessageRef(id = 9_999, kind = MessageKind.SMS))

        compose.onNodeWithText("message number $THREAD_LENGTH", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("message number 3", useUnmergedTree = true).assertCountEquals(0)
    }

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
        // The sender's network's claim, which is a different clock from the
        // one above and the pair FR-M20's details screen shows (step 1.7a).
        sentAt = SENT_MS,
        box = box,
        isRead = true,
    )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)

        /** A SIM the platform would not name, so the slot has to speak for it. */
        val UNNAMED = Sim(subscriptionId = 9, displayName = "", slotIndex = 1)

        /** Where an MMS keeps its content: a row of the part table (docs/04 §2). */
        const val PART_URI = "content://mms/part/12"

        /** The `_id` of the row that stands for a message not yet fetched. */
        const val WAITING_ROW = 11L

        /** Portrait, like a photo off a phone, so the height cap is reached. */
        const val PHOTO_COLOUR = 0xFF00695C.toInt()
        const val PHOTO_WIDTH = 900
        const val PHOTO_HEIGHT = 1200

        /** Long enough that the first message and the last cannot share a screen. */
        const val THREAD_LENGTH = 60

        /** 5 December 2026, 17:00 UTC, and messages earlier the same day. */
        const val NOW = 1_796_490_000_000L

        /**
         * What every fixture's `date_sent` says: a minute and a half before
         * `TODAY_0941`, so a details screen showing one column for the other
         * shows a visibly different time (step 1.7a).
         */
        const val SENT_MS = 1_796_463_570_000L
        const val TODAY_0941 = 1_796_463_660_000L
        const val TODAY_1215 = 1_796_472_900_000L
        const val TODAY_1232 = 1_796_473_920_000L
        const val YESTERDAY_2010 = 1_796_415_000_000L
        const val OLDER_1105 = 1_795_863_900_000L
    }
}
