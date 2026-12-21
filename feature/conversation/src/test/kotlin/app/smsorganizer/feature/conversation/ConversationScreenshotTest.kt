package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Sim
import app.smsorganizer.core.model.ref
import app.smsorganizer.feature.conversation.components.MessageDetailsDialog
import app.smsorganizer.feature.conversation.components.WhyCategoryDialog
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.test.FakeImageLoaderEngine
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/**
 * TC-UI-02 (docs/07 §3.12): the conversation in light, in dark, and at font
 * scale 2.0, against baselines committed next to this test.
 *
 * TC-UI-02 asks for sent, failed and delivered, and step 1.4d is where the last
 * of the three became drawable: the delivery report `SmsStatusReceiver` brings
 * back is what fills the provider's `status` column. The seeded thread carries
 * all four states a message can be in, plus the SIM badge and the composer the
 * same step added.
 *
 * Font scale 2.0 is where this screen breaks first: body text, a time, a state
 * and a SIM share one bubble of bounded width, and the composer below holds a
 * SIM chooser, a growing text box and a button on one line.
 *
 * Dynamic colour is off everywhere, and the zone is pinned to UTC. Either one
 * left floating would make the baseline depend on the machine that recorded it
 * -- the wallpaper palette in one case, which calendar day a message falls in
 * in the other.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConversationScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Every image request answered with one flat rectangle.
     *
     * A baseline of a real photo would mean committing a photo, and decoding it
     * on the JVM, and getting the same pixels out of every machine's decoder.
     * What this baseline is for is the *layout* an image puts a bubble in -- its
     * place above the caption, its rounded corners, how much of the screen a
     * tall one is allowed -- and a solid colour shows all of that.
     *
     * Replacing the process-wide loader is Coil's "delicate" API because an app
     * that did it would race its own composition. A test is the case it is for:
     * one loader, set before the first frame, never swapped again.
     */
    @OptIn(DelicateCoilApi::class)
    @Before
    fun serveFlatColoursInsteadOfPhotos() {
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
    fun conversationInLightTheme() = capture("conversation_light") { Conversation(darkTheme = false) }

    @Test
    fun conversationInDarkTheme() = capture("conversation_dark") { Conversation(darkTheme = true) }

    @Test
    fun conversationAtDoubleFontScale() =
        capture("conversation_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Conversation(darkTheme = false)
            }
        }

    /**
     * TC-UI-08's other half: the selection bar in place of the thread's own,
     * the count, and a tinted bubble. Two messages selected rather than one,
     * because the plural is what the bar says most of the time and a baseline
     * at one would not show it (step 1.7d).
     *
     * The last two messages and not the first two: the list opens at its
     * newest, so a selection at the top is scrolled off the baseline and the
     * tint -- the only thing on this screen that says *which* two -- would not
     * be in the picture at all.
     */
    @Test
    fun conversationInSelectionMode() =
        capture("conversation_selection") {
            Conversation(
                darkTheme = false,
                selected = setOf(MessageRef(4, MessageKind.SMS), MessageRef(5, MessageKind.SMS)),
            )
        }

    @Test
    fun emptyConversation() = capture("conversation_empty") { Conversation(darkTheme = false, messages = emptyList()) }

    /**
     * Step 1.5b's half of TC-MMS-01 and TC-MMS-02: a group thread holding a
     * picture with a caption, a picture with none, something that is not a
     * picture at all, and a name over each bubble saying who sent it.
     */
    @Test
    fun groupConversationWithAttachments() =
        capture("conversation_mms") {
            SmsOrganizerTheme(darkTheme = false, dynamicColor = false) {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "Sakura, Ravi",
                            messages = SEEDED_GROUP_MESSAGES,
                            isLoading = false,
                            senderNames = SEEDED_SENDERS,
                        ),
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
                    now = NOW,
                    zone = UTC,
                )
            }
        }

    /**
     * Step 1.5d-ii's half of TC-MMS-03: the three things a thread can say about
     * a message that has not been downloaded, on one screen.
     *
     * All three at once because they differ by a word and a colour, and the
     * thing a baseline is for is that the three are *distinguishable*: one
     * waiting with a Download beside it, one whose fetch failed drawn in the
     * error colour with Try again, and one the carrier no longer holds with no
     * button at all.
     */
    @Test
    fun groupConversationWithAttachmentsInDarkTheme() =
        capture("conversation_mms_dark") {
            SmsOrganizerTheme(darkTheme = true, dynamicColor = false) {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "Sakura, Ravi",
                            messages = SEEDED_GROUP_MESSAGES,
                            isLoading = false,
                            senderNames = SEEDED_SENDERS,
                        ),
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
                    now = NOW,
                    zone = UTC,
                )
            }
        }

    /**
     * Step 1.5d-ii's half of TC-MMS-03: the three things a thread can say about
     * a message that has not been downloaded, on one screen.
     *
     * All three at once because they differ by a word and a colour, and the
     * thing a baseline is for is that the three are *distinguishable*: one
     * waiting with a Download beside it, one whose fetch failed drawn in the
     * error colour with Try again, and one the carrier no longer holds with no
     * button at all.
     */

    @Test
    fun waitingMmsStates() =
        capture("conversation_mms_waiting") {
            SmsOrganizerTheme(darkTheme = false, dynamicColor = false) {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "Sakura",
                            messages = SEEDED_WAITING_MESSAGES,
                            isLoading = false,
                        ),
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
                    now = NOW,
                    zone = UTC,
                )
            }
        }

    /**
     * TC-UI-06 (step 1.7a): what is known about one message, which is the only
     * visible thing this step adds.
     *
     * Captured as the dialog's own node rather than through `onRoot`, because a
     * dialog is a window of its own: the root is the thread behind it, with no
     * dialog in it at all.
     *
     * The seeded message is the interesting one and not the tidy one -- a
     * received message whose sender's network gave no `date_sent`, carried by a
     * SIM that is no longer in the phone, with no delivery report. All three
     * lines therefore read as words rather than values, which is exactly what
     * TC-DET-01 is about and what a blank would look like if it came back.
     */
    @Test
    fun waitingMmsStatesInDarkTheme() =
        capture("conversation_mms_waiting_dark") {
            SmsOrganizerTheme(darkTheme = true, dynamicColor = false) {
                ConversationScreen(
                    state =
                        ConversationUiState(
                            title = "Sakura",
                            messages = SEEDED_WAITING_MESSAGES,
                            isLoading = false,
                        ),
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
                    now = NOW,
                    zone = UTC,
                )
            }
        }

    /**
     * TC-UI-06 (step 1.7a): what is known about one message, which is the only
     * visible thing this step adds.
     *
     * Captured as the dialog's own node rather than through `onRoot`, because a
     * dialog is a window of its own: the root is the thread behind it, with no
     * dialog in it at all.
     *
     * The seeded message is the interesting one and not the tidy one -- a
     * received message whose sender's network gave no `date_sent`, carried by a
     * SIM that is no longer in the phone, with no delivery report. All three
     * lines therefore read as words rather than values, which is exactly what
     * TC-DET-01 is about and what a blank would look like if it came back.
     */

    @Test
    fun messageDetailsInLightTheme() = captureDialog("message_details_light") { Details(darkTheme = false) }

    @Test
    fun messageDetailsInDarkTheme() = captureDialog("message_details_dark") { Details(darkTheme = true) }

    /**
     * The dialog's own risk, and the reason it is a dialog: a label and a
     * localised date-and-time do not share a line at this font scale, and
     * `AlertDialog` scrolls its own body when the five rows no longer fit
     * (NFR-7).
     *
     * The scale is set on the **configuration**, not through `LocalDensity` the
     * way the three baselines above it are. A dialog is a window of its own
     * with a composition of its own, and its `LocalDensity` is re-provided from
     * that window -- so a provider wrapped around the caller reaches the thread
     * behind the dialog and nothing inside it. The first version of this
     * recorded a baseline pixel-for-pixel identical to
     * [messageDetailsInLightTheme], which is what a screenshot test looks like
     * when it is testing nothing.
     */
    @Test
    @Config(fontScale = 2f)
    fun messageDetailsAtDoubleFontScale() = captureDialog("message_details_font_scale_2") { Details(darkTheme = false) }

    /**
     * "Why this category?" (step 2.2d), with the longest of its nine sentences
     * (a DLT header's), because that is the one that overflows first at a large
     * font scale (NFR-7).
     */
    @Test
    fun whyThisCategoryInLightTheme() = captureDialog("why_category_light") { Why() }

    @Test
    @Config(fontScale = 2f)
    fun whyThisCategoryAtDoubleFontScale() = captureDialog("why_category_font_scale_2") { Why() }

    // ---- TC-UI-10 and TC-UI-11 (step 2.8p): the dark half of this screen's other states. ----
    //
    // `conversation_dark` holds the thread and its bubbles, and not a dialog, a selection bar, a
    // photo or a message still at the carrier. Which of those is a *colour role* this module had
    // never drawn in dark was measured, one role of the dark scheme mutated at a time:
    //
    //   secondaryContainer -> conversation_selection_dark alone. New: nothing here had it.
    //   surfaceContainerHigh -> why_category_dark **and message_details_dark**, which already had
    //                     it. So the second dialog is not a new role, it is a second dialog.
    //   error -> conversation_mms_waiting_dark and conversation_selection_dark, **and
    //                     conversation_dark**, which already had a failed send in it.
    //
    // So only the selection bar closes a role gap here. The rest close composition gaps -- a
    // photo's bubble, three carrier states that must stay distinguishable (docs/07 §3.12), a code
    // meant to be read at a glance -- which is a smaller claim than the one this comment made in
    // its first draft, and the one the runs support.

    /**
     * "Why this category?" in dark (TC-UI-10). It had a light baseline and a font-scale one and no
     * dark, which for a dialog is the gap worth closing first: a dialog is its own window on
     * `surfaceContainerHigh`, a role the thread behind it never draws.
     */
    @Test
    fun whyThisCategoryInDarkTheme() = captureDialog("why_category_dark") { Why(darkTheme = true) }

    /** Selection mode in dark (TC-UI-11): the bar that replaces the top bar, and two tinted bubbles. */
    @Test
    fun conversationInSelectionModeInDarkTheme() =
        capture("conversation_selection_dark") {
            Conversation(
                darkTheme = true,
                selected = setOf(MessageRef(4, MessageKind.SMS), MessageRef(5, MessageKind.SMS)),
            )
        }

    /** The OTP chip in dark (TC-UI-11): the one element in a thread that exists to be read at a glance. */
    @Test
    fun conversationWithAnOtpChipInDarkTheme() =
        capture("conversation_otp_chip_dark") {
            Conversation(
                darkTheme = true,
                messages = listOf(SEEDED_DETAILS_MESSAGE),
                otps = mapOf(SEEDED_DETAILS_MESSAGE.ref to "482913"),
            )
        }

    /**
     * The OTP chip (FR-S4, step 2.3a) under a bank's code, in the thread a user
     * would be reading with the code in hand.
     */
    @Test
    fun conversationWithAnOtpChip() =
        capture("conversation_otp_chip") {
            Conversation(
                darkTheme = false,
                messages = listOf(SEEDED_DETAILS_MESSAGE),
                otps = mapOf(SEEDED_DETAILS_MESSAGE.ref to "482913"),
            )
        }

    @Composable
    private fun Why(darkTheme: Boolean = false) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            WhyCategoryDialog(
                explanation = CategoryExplanation(Category.TRANSACTIONAL, CategoryExplanation.Basis.DLT_SUFFIX),
                onDismiss = {},
            )
        }
    }

    @Composable
    private fun Details(darkTheme: Boolean) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            MessageDetailsDialog(
                details = messageDetails(SEEDED_DETAILS_MESSAGE, sims = SEEDED_SIMS),
                onDismiss = {},
                zone = UTC,
            )
        }
    }

    @Composable
    private fun Conversation(
        darkTheme: Boolean,
        messages: List<Message> = SEEDED_MESSAGES,
        selected: Set<MessageRef> = emptySet(),
        otps: Map<MessageRef, String> = emptyMap(),
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            ConversationScreen(
                state =
                    ConversationUiState(
                        title = "Sakura",
                        messages = messages,
                        isLoading = false,
                        // Short, so the composer is one line and the send button
                        // is drawn in its enabled state.
                        draft = "Almost there",
                        sims = SEEDED_SIMS,
                        sendingSubscriptionId = AIRTEL_SUBSCRIPTION,
                        selected = selected,
                        otps = otps,
                    ),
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
                now = NOW,
                zone = UTC,
            )
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }

    /**
     * The same, for a composable that puts itself in a dialog window.
     * `onRoot` would capture the empty space behind it.
     */
    private fun captureDialog(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onNode(isDialog()), "src/test/screenshots/$name.png")
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        /**
         * A received message with every absence the details screen has words
         * for: no `date_sent`, a `sub_id` no SIM in [SEEDED_SIMS] answers to,
         * and no delivery report. Addressed by a DLT header, because that is
         * what most of an Indian inbox is addressed by and what FR-M20's
         * "sender address as it arrived" is for (synthetic, CLAUDE.md).
         */
        val SEEDED_DETAILS_MESSAGE =
            Message(
                id = 31,
                threadId = 7,
                address = "AX-HDFCBK-T",
                body = "482913 is your OTP for HDFC Bank. Do not share.",
                timestamp = NOW - 60_000L,
                sentAt = null,
                box = MessageBox.INBOX,
                isRead = true,
                subscriptionId = 77,
            )

        /**
         * A flat teal in place of every photo, 16:9 and landscape -- the shape
         * a phone camera held sideways produces, and short enough that the
         * whole two-message thread fits in one screen, sender names included.
         * How tall a *portrait* photo is allowed to get is a number, not a
         * picture, and `ConversationScreenTest` asserts it in dp.
         */
        const val PHOTO_COLOUR = 0xFF00695C.toInt()
        const val PHOTO_WIDTH = 1200
        const val PHOTO_HEIGHT = 675

        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L

        const val JIO_SUBSCRIPTION = 3
        const val AIRTEL_SUBSCRIPTION = 8

        /**
         * Two SIMs, because the badge and the picker only exist on a phone that
         * has a choice -- a single-SIM baseline would leave both undrawn and
         * prove nothing about either. Named, and coloured the way the system
         * tints them, so the baseline shows the dots as a user would see them.
         */
        val SEEDED_SIMS =
            listOf(
                Sim(
                    subscriptionId = JIO_SUBSCRIPTION,
                    displayName = "Jio",
                    slotIndex = 0,
                    colour = 0xFFD32F2F.toInt(),
                ),
                Sim(
                    subscriptionId = AIRTEL_SUBSCRIPTION,
                    displayName = "Airtel",
                    slotIndex = 1,
                    colour = 0xFF1976D2.toInt(),
                ),
            )

        /**
         * One thread, three messages that have not arrived (step 1.5d-ii): one
         * worth asking for, one whose last fetch was refused, and one past the
         * carrier's own `exp`. Sizes differ so the figure beside each is
         * visibly the carrier's own and not a constant.
         *
         * Synthetic throughout (CLAUDE.md).
         */
        val SEEDED_WAITING_MESSAGES =
            listOf(
                waiting(id = 1, at = 1_796_472_900_000L, sizeBytes = 240_000, expiresAt = NOW + 86_400_000L),
                waiting(
                    id = 2,
                    at = 1_796_473_920_000L,
                    sizeBytes = 1_900_000,
                    expiresAt = NOW + 86_400_000L,
                    failed = true,
                ),
                waiting(id = 3, at = 1_796_474_400_000L, sizeBytes = 512_000, expiresAt = NOW - 1),
            )

        private fun waiting(
            id: Long,
            at: Long,
            sizeBytes: Long,
            expiresAt: Long?,
            failed: Boolean = false,
        ) = Message(
            id = id,
            threadId = 7,
            address = "+919876500000",
            body = "",
            timestamp = at,
            box = MessageBox.INBOX,
            isRead = false,
            kind = MessageKind.MMS,
            waiting = MmsWaiting(failed = failed, sizeBytes = sizeBytes, expiresAt = expiresAt),
        )

        /**
         * Synthetic messages (CLAUDE.md), chosen to put every state this screen
         * can draw on one screen: a "Yesterday" heading and a "Today" one,
         * received and sent bubbles either side, a delivered message, a send
         * that failed and carries a Retry, one still on its way, and a body
         * long enough to wrap against the bubble's maximum width. A heading for
         * an older day carries a date instead, which `ConversationScreenTest`
         * covers -- it is the same separator with different words in it.
         */
        val SEEDED_MESSAGES =
            listOf(
                Message(
                    id = 1,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Are we still on for dinner tomorrow? I can book the place near the station if you want.",
                    timestamp = 1_796_415_000_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                    subscriptionId = JIO_SUBSCRIPTION,
                ),
                Message(
                    id = 2,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Yes, book it",
                    timestamp = 1_796_415_600_000L,
                    box = MessageBox.SENT,
                    isRead = true,
                    subscriptionId = JIO_SUBSCRIPTION,
                    delivery = DeliveryStatus.DELIVERED,
                ),
                Message(
                    id = 3,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Running late, start without me",
                    timestamp = 1_796_463_660_000L,
                    box = MessageBox.FAILED,
                    isRead = true,
                    subscriptionId = AIRTEL_SUBSCRIPTION,
                ),
                Message(
                    id = 4,
                    threadId = 7,
                    address = "+919876500000",
                    body = "No problem, see you soon",
                    timestamp = 1_796_472_900_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                    subscriptionId = JIO_SUBSCRIPTION,
                ),
                Message(
                    id = 5,
                    threadId = 7,
                    address = "+919876500000",
                    body = "On my way",
                    timestamp = 1_796_473_920_000L,
                    box = MessageBox.OUTBOX,
                    isRead = true,
                    subscriptionId = AIRTEL_SUBSCRIPTION,
                ),
            )

        /** Two people, so each bubble has to say which of them sent it. */
        val SEEDED_SENDERS =
            mapOf(
                "+919876500000" to "Sakura",
                "+919876500001" to "Ravi",
            )

        /**
         * A group thread of MMS, synthetic (CLAUDE.md): a photo with a
         * caption, and a video, which phase 1 names instead of playing.
         *
         * Two, and no reply of ours -- which the other four baselines all show
         * -- because a thread opens at its newest message, and a third bubble
         * pushes the first one's sender name off the top of the baseline. The
         * name over each bubble is half of what this picture is here to prove.
         *
         * The part uris are the shape the provider really hands over (docs/04
         * §2); nothing opens them here, because the fake loader answers first.
         */
        val SEEDED_GROUP_MESSAGES =
            listOf(
                Message(
                    id = 1,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Found the place",
                    timestamp = 1_796_463_660_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                    kind = MessageKind.MMS,
                    attachments = listOf(Attachment("content://mms/part/12", "image/jpeg")),
                ),
                Message(
                    id = 3,
                    threadId = 7,
                    address = "+919876500001",
                    body = "",
                    timestamp = 1_796_473_920_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                    kind = MessageKind.MMS,
                    attachments = listOf(Attachment("content://mms/part/16", "video/mp4")),
                ),
            )
    }
}
