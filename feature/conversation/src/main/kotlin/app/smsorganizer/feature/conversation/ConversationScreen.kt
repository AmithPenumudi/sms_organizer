package app.smsorganizer.feature.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.components.MessageComposer
import app.smsorganizer.core.designsystem.components.ScheduleNoticeBar
import app.smsorganizer.core.designsystem.copyToClipboard
import app.smsorganizer.core.domain.holdsOneTimeCode
import app.smsorganizer.core.domain.maskOneTimeCode
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Sim
import app.smsorganizer.core.model.isStalledSend
import app.smsorganizer.core.model.ref
import app.smsorganizer.feature.conversation.components.DaySeparator
import app.smsorganizer.feature.conversation.components.MessageBubble
import app.smsorganizer.feature.conversation.components.MessageDetailsDialog
import app.smsorganizer.feature.conversation.components.MessageOtpChip
import app.smsorganizer.feature.conversation.components.MessageUndoBar
import app.smsorganizer.feature.conversation.components.ThreadBar
import app.smsorganizer.feature.conversation.components.ThreadDialogs
import app.smsorganizer.feature.conversation.components.ThreadOrganise
import app.smsorganizer.feature.conversation.components.WhyCategoryDialog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import app.smsorganizer.core.designsystem.components.simLabel as simName

/**
 * One conversation (FR-M6): its messages, oldest first, in bubbles under a
 * heading for each day.
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * @param onRetry sends a message that failed again, from the Retry beside its
 *   bubble (step 1.4c's `RetrySend`).
 * @param onDownload asks for a message still at the carrier, from the button on
 *   its bubble (step 1.5d-ii's `DownloadWaitingMms`).
 * @param onBlockSender blocks whoever this thread is with (FR-M12, step
 *   1.6d). Offered from the overflow rather than as an icon, because it is one
 *   tap away from hiding every message a sender ever sends and a bare icon in a
 *   bar is tapped by accident.
 * @param onForward sends a message's words on to somebody new (FR-M18, step
 *   1.7b). Navigation, which is the composition root's job: nothing is written
 *   here and nothing is written anywhere until the user has chosen a recipient
 *   in the composer and sent it, which is the whole of "the original thread is
 *   unchanged" (TC-FWD-01). The *message* crosses rather than its body alone,
 *   because what a destination's arguments are is the graph's decision and not
 *   half of one taken here -- and the graph is where TC-FWD-01's "no recipient"
 *   is asserted.
 *
 * FR-M17's entry point needs no parameter of its own: it sits in the thread's
 * sender overflow (step 1.7c), it is decided entirely by
 * [ConversationUiState.contactTarget], and handing the user to the contacts app
 * returns nothing for a ViewModel to hear about.
 * @param openAt the message to open the thread at, when the user arrived from a
 *   search result rather than from the inbox (TC-SRCH-01). Null opens the
 *   thread at its newest message, which is how it is reached every other way.
 * @param onWhyThisCategory opens "Why this category?" from the overflow (step
 *   2.2d); null offers no item. @param onDismissWhy closes its dialog.
 * @param now the clock, passed in, so that "Today" means the same thing in a
 *   screenshot as it did when the baseline was recorded (docs/03 §4).
 * @param zone the time zone the day headings are worked out in. Which calendar
 *   day a message falls in is the one thing on this screen that depends on it.
 *
 * `LongMethod` is suppressed: the screen is one call per thing it shows and one callback per thing the user can do,
 * and the sixty-first line is `onMarkSelectedUnread` (step 2.35); a holder around the callbacks would only move them.
 */
@Suppress("LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod") // Its length is one line per event and per state field handed down.
@Composable
fun ConversationScreen(
    state: ConversationUiState,
    onBack: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
    onBlockSender: () -> Unit,
    onForward: (Message) -> Unit,
    onToggleSelection: (MessageRef) -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onMarkSelectedRead: () -> Unit,
    onUndoDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onMarkSelectedUnread: () -> Unit = {},
    onWhyThisCategory: (() -> Unit)? = null,
    onDismissWhy: () -> Unit = {},
    onDismissBlockRefused: () -> Unit = {},
    organise: ThreadOrganise? = null,
    onSchedule: ((Long) -> Unit)? = null,
    exactAllowed: () -> Boolean = { true },
    onOpenExactSettings: () -> Unit = {},
    onDismissScheduleNotice: () -> Unit = {},
    openAt: MessageRef? = null,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // Back leaves the selection before it leaves the thread (TC-SEL-04). The
    // same decision the inbox made in 1.7d: a user who has just selected six
    // messages by accident should not have to find the X.
    BackHandler(enabled = state.isSelecting) { onClearSelection() }
    ThreadDialogs(state, onDismissWhy, onDismissBlockRefused)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            ThreadBar(
                state = state,
                onBack = onBack,
                onBlockSender = onBlockSender,
                onClearSelection = onClearSelection,
                onDeleteSelected = onDeleteSelected,
                onMarkSelectedRead = onMarkSelectedRead,
                onMarkSelectedUnread = onMarkSelectedUnread,
                onWhyThisCategory = onWhyThisCategory,
                organise = organise,
            )
        },
        snackbarHost = { ThreadNotices(state, now, zone, onUndoDelete, onDismissScheduleNotice) },
        bottomBar = {
            ThreadComposer(
                state = state,
                onDraftChange = onDraftChange,
                onSelectSim = onSelectSim,
                onSend = onSend,
                onSchedule = onSchedule,
                exactAllowed = exactAllowed,
                onOpenExactSettings = onOpenExactSettings,
                now = now,
            )
        },
    ) { insets ->
        when {
            state.isLoading -> {
                Loading(modifier = Modifier.padding(insets))
            }

            state.isEmpty -> {
                Empty(modifier = Modifier.padding(insets))
            }

            else -> {
                Messages(
                    messages = state.messages,
                    sims = state.sims,
                    senderNames = state.senderNames,
                    otps = state.otps,
                    canFetchMms = state.canFetchMms,
                    openAt = openAt,
                    now = now,
                    zone = zone,
                    onRetry = onRetry,
                    onDownload = onDownload,
                    onForward = onForward,
                    selected = state.selected,
                    isSelecting = state.isSelecting,
                    onToggleSelection = onToggleSelection,
                    modifier = Modifier.padding(insets),
                )
            }
        }
    }
}

@Composable
private fun Messages(
    messages: List<Message>,
    sims: List<Sim>,
    senderNames: Map<String, String>,
    canFetchMms: Boolean,
    openAt: MessageRef?,
    now: Long,
    zone: ZoneId,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
    onForward: (Message) -> Unit,
    selected: Set<MessageRef>,
    isSelecting: Boolean,
    onToggleSelection: (MessageRef) -> Unit,
    otps: Map<MessageRef, String>,
    modifier: Modifier = Modifier,
) {
    val items = remember(messages, zone) { conversationItems(messages, zone) }
    val today = remember(now, zone) { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val listState = rememberLazyListState()

    // A thread opens at its newest message, the way the user left it -- unless
    // the user came from a search result, in which case it opens at the message
    // that matched (TC-SRCH-01). That happens once: having arrived there, this
    // is an ordinary thread again, and the next message scrolls to the bottom
    // like any other.
    //
    // Keyed on the count rather than the list, so a message arriving scrolls
    // down but a re-read that changes nothing does not yank the list from under
    // a reader who has scrolled up.
    val target = remember(items, openAt) { openAt?.let(items::indexOfMessage) ?: NOT_IN_THE_LIST }
    var arrived by remember { mutableStateOf(false) }

    LaunchedEffect(items.size, target) {
        if (items.isNotEmpty()) {
            if (target != NOT_IN_THE_LIST && !arrived) {
                listState.scrollToItem(target)
                arrived = true
            } else {
                listState.scrollToItem(items.lastIndex)
            }
        }
    }

    KeepBottomInPlace(listState)

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().testTag(ConversationTestTags.MESSAGE_LIST),
    ) {
        items(
            count = items.size,
            // Stable keys, so a message arriving at the bottom moves the rows
            // above it instead of re-composing them.
            //
            // The kind is in the key and not only the id: `content://sms` and
            // `content://mms` both count `_id` from 1 (docs/04 §3), so a thread
            // can hold an SMS 42 and an MMS 42, and a `LazyColumn` throws on a
            // duplicate key -- a crash on opening the thread, not a wrong pixel.
            key = { index ->
                when (val item = items[index]) {
                    is ConversationItem.Day -> "day:${item.date}"
                    is ConversationItem.Bubble -> "message:${item.message.kind}:${item.message.id}"
                }
            },
        ) { index ->
            when (val item = items[index]) {
                is ConversationItem.Day -> {
                    DaySeparator(label = dayLabel(item.date, today))
                }

                is ConversationItem.Bubble -> {
                    MessageRow(
                        message = item.message,
                        sims = sims,
                        senderNames = senderNames,
                        otp = otps[item.message.ref],
                        now = now,
                        zone = zone,
                        onRetry = onRetry,
                        onDownload = onDownload,
                        onForward = onForward,
                        isSelected = item.message.ref in selected,
                        isSelecting = isSelecting,
                        canFetchMms = canFetchMms,
                        onToggleSelection = onToggleSelection,
                    )
                }
            }
        }
    }
}

/**
 * One bubble, the menu its long press opens, and the details that menu can ask
 * for (steps 1.7a and 1.7b).
 *
 * Whether the menu is open, and whether the details are, is `remember`ed here
 * rather than held in [ConversationUiState] -- the same decision the inbox made
 * for its own long-press menu in 1.6c, for the same two reasons: it is one
 * row's transient state that means nothing once the row scrolls away, and
 * putting it in the state would make opening a menu a reason to re-emit the
 * whole thread.
 *
 * `Box` so the menu is anchored to this bubble and not to the list, which is
 * what a `DropdownMenu` positions itself against (step 1.6c).
 */
@Composable
private fun MessageRow(
    message: Message,
    sims: List<Sim>,
    senderNames: Map<String, String>,
    otp: String?,
    now: Long,
    zone: ZoneId,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
    onForward: (Message) -> Unit,
    isSelected: Boolean,
    isSelecting: Boolean,
    onToggleSelection: (MessageRef) -> Unit,
    canFetchMms: Boolean,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }

    // FR-S11: while a call is in progress and masking is on, the message's code is
    // hidden everywhere this row draws or hands on its words, until the chip is
    // tapped. `shown` is what the bubble, its menu's Copy and its Forward all see,
    // so none of them is a way round the mask. Reset when masking turns off or on.
    val masking = LocalMaskOtp.current
    var revealed by remember(message.ref, masking) { mutableStateOf(false) }
    // By the label's code **or by the words themselves**: a message nothing has labelled
    // yet (the scan has not reached it) can still hold a code, and masking only what
    // is labelled would show it plainly during the call. Such a message has no chip,
    // so it stays hidden for the call: the safe way to be wrong.
    val hidden = masking && (otp != null || holdsOneTimeCode(message.body)) && !revealed
    val shown = if (hidden) message.copy(body = maskOneTimeCode(message.body)) else message

    // The row carries the tint and the selected state, not the bubble: a
    // selection is of a message, and a half-width bubble tinted on one side of
    // the screen reads as a colour, where a full-width band reads as a
    // selection (step 1.7d).
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (isSelected) {
                        Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        Modifier
                    },
                ),
    ) {
        Column {
            MessageBubble(
                message = shown,
                timeLabel = bubbleTime(message.timestamp, zone),
                isOutgoing = message.isOutgoing,
                onRetry = { onRetry(message.id) },
                modifier = Modifier.testTag(ConversationTestTags.bubble(message.kind, message.id)),
                simLabel = simLabel(message.subscriptionId, sims),
                // Only on what arrived: our own messages are "You", whoever else is
                // in the thread, and in a group they carry the address they were
                // sent *to*, which would name the wrong person.
                senderName = if (message.isOutgoing) null else senderNames[message.address],
                // The clock the rest of the screen already takes, for the same
                // reason: a message that expires has to look the same in a
                // screenshot as it did when the baseline was recorded (step
                // 1.5d-ii).
                waitingState = message.waitingState(now, canFetchMms),
                isStalled = message.isStalledSend(now),
                onDownload = { onDownload(message.id) },
                // Long press starts or extends a selection; a tap toggles one
                // only once a selection is live, and otherwise opens the menu
                // (TC-SEL-02). A long press cannot mean both "select" and "open
                // the menu", so the menu keeps the tap -- the reverse of the
                // inbox, where a row's tap already opens the thread.
                onTap = {
                    if (isSelecting) onToggleSelection(message.ref) else menuOpen = true
                },
                onLongPress = { onToggleSelection(message.ref) },
                isSelected = isSelected,
            )

            // The code, with its own button (FR-S4, TC-OTPUI-01); hidden behind a tap
            // while a call is in progress and masking is on (FR-S11, TC-CALL-05).
            otp?.let { code ->
                MessageOtpChip(message = message, code = code, hidden = hidden, onReveal = { revealed = true })
            }
        }

        MessageActions(
            message = shown,
            expanded = menuOpen,
            onDismiss = { menuOpen = false },
            onForward = onForward,
            onDetails = { detailsOpen = true },
        )

        if (detailsOpen) {
            MessageDetailsDialog(
                details = messageDetails(message, sims),
                onDismiss = { detailsOpen = false },
                zone = zone,
            )
        }
    }
}

/**
 * What a long press on a bubble offers: copy its words, forward them, and see
 * what the provider knows about the message (steps 1.7a, 1.7b).
 *
 * Its own composable since 1.7b, when the third item took [MessageRow] towards
 * detekt's method length -- the same split `RetryButton` got out of
 * `MessageBubble` in 1.7a, and for the same reason.
 *
 * **The copy is done here and not sent out as an event**, which is the one place
 * this screen departs from "state in, events out" (docs/03 §2) and is worth the
 * sentence. The rule's subject is the ViewModel -- no screen may hold one, and
 * none does. A clipboard is not state and nothing comes back from it: it is
 * an effect with no result, no failure the user can act on and nothing to
 * persist, in the same family as the `AsyncImage` a bubble draws its photo with.
 * Routing it through the ViewModel would buy an interface, an implementation of
 * it in a module that has no other reason to exist and a fake, to move four
 * lines further from the button that causes them. What *is* kept out of here is the
 * decision -- whether these words are a one-time code is `holdsOneTimeCode` in
 * `core:domain`, next to the extractor that defines what an OTP is.
 *
 * **Forward is the opposite**: it does nothing here but close the menu and
 * report the message. It is navigation, and navigation is the composition
 * root's (docs/03 §2). That is also the whole of TC-FWD-01's third claim --
 * forwarding writes nothing to the thread it was started from, because
 * forwarding writes nothing anywhere.
 *
 * Forward is also the one item that is not always here: a message whose content
 * is not all words is not offered it (`canBeForwarded`, step 1.7b).
 */
@Composable
private fun MessageActions(
    message: Message,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onForward: (Message) -> Unit,
    onDetails: () -> Unit,
) {
    val context = LocalContext.current

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.conversation_copy)) },
            onClick = {
                // Closed first, for 1.6c's reason: a menu left open hangs over
                // whatever answers the tap.
                onDismiss()
                // Exactly the body. Not the body with the sender in front of
                // it, not with the time after it, and not trimmed -- what the
                // user asked to copy is the message (TC-FWD-02).
                copyToClipboard(
                    context = context,
                    text = message.body,
                    isSensitive = holdsOneTimeCode(message.body),
                )
            },
            modifier = Modifier.testTag(ConversationTestTags.copy(message.kind, message.id)),
        )

        if (message.canBeForwarded()) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_forward)) },
                onClick = {
                    onDismiss()
                    // The message, and nothing done to it: what the composer
                    // is opened with is the graph's decision (TC-FWD-01).
                    onForward(message)
                },
                modifier = Modifier.testTag(ConversationTestTags.forward(message.kind, message.id)),
            )
        }

        DropdownMenuItem(
            text = { Text(stringResource(R.string.conversation_details)) },
            onClick = {
                onDismiss()
                onDetails()
            },
            modifier = Modifier.testTag(ConversationTestTags.details(message.kind, message.id)),
        )
    }
}

/**
 * Which SIM carried a message, in as few words as possible, or null when there
 * is nothing worth saying.
 *
 * Null on a phone with one SIM, or with none it will tell us about: FR-M4 asks
 * for the SIM to be *shown*, and a badge reading "SIM 1" under every message on
 * a single-SIM phone shows nothing. Null too for a message whose SIM is not in
 * the phone any more -- naming a subscription id the user cannot match to
 * anything is worse than saying nothing.
 */
@Composable
private fun simLabel(
    subscriptionId: Int,
    sims: List<Sim>,
): String? {
    val sim = sims.takeIf { it.size > 1 }?.firstOrNull { it.subscriptionId == subscriptionId }
    return sim?.let { simName(it) }
}

/**
 * "Today" and "Yesterday" where they apply, and the date otherwise. The two
 * words are what a reader actually scans for, and they cannot be computed from
 * the date alone -- they need to know what day it is now.
 */
@Composable
private fun dayLabel(
    date: LocalDate,
    today: LocalDate,
): String =
    when (date) {
        today -> stringResource(R.string.conversation_today)
        today.minusDays(1) -> stringResource(R.string.conversation_yesterday)
        else -> dayDate(date)
    }

@Composable
private fun Loading(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.conversation_loading)
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier =
                Modifier
                    .testTag(ConversationTestTags.LOADING)
                    .semantics { contentDescription = loading },
        )
    }
}

@Composable
private fun Empty(modifier: Modifier = Modifier) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(32.dp)
                .testTag(ConversationTestTags.EMPTY),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.conversation_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(name = "Conversation", showBackground = true)
@Composable
private fun ConversationScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        ConversationScreen(
            state =
                ConversationUiState(
                    title = "Sakura",
                    messages =
                        listOf(
                            Message(
                                id = 1,
                                threadId = 7,
                                address = "+919876500000",
                                body = "Dinner at 7?",
                                timestamp = PREVIEW_YESTERDAY,
                                box = MessageBox.INBOX,
                                isRead = true,
                            ),
                            Message(
                                id = 2,
                                threadId = 7,
                                address = "+919876500000",
                                body = "Yes -- on my way",
                                timestamp = PREVIEW_TODAY,
                                box = MessageBox.SENT,
                                isRead = true,
                            ),
                        ),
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
            now = PREVIEW_NOW,
            zone = ZoneId.of("UTC"),
        )
    }
}

/** 5 December 2026, 17:00 UTC, so the preview reads the same at any hour. */
private const val PREVIEW_NOW = 1_796_490_000_000L
private const val PREVIEW_TODAY = 1_796_472_900_000L
private const val PREVIEW_YESTERDAY = 1_796_415_000_000L

/**
 * Where [ref]'s bubble sits in the list, or [NOT_IN_THE_LIST].
 *
 * Not the message's own position among the messages: the day headings are items
 * too (`conversationItems`), so a thread spanning three days has three rows in
 * it that are nobody's message.
 */
private fun List<ConversationItem>.indexOfMessage(ref: MessageRef): Int =
    indexOfFirst { item -> item is ConversationItem.Bubble && item.message.ref == ref }

/**
 * What a search result that is no longer here comes to: a message deleted since
 * the search, or one in a thread this screen is not showing. The thread opens at
 * its newest message instead, which is better than opening at nothing.
 */
private const val NOT_IN_THE_LIST = -1
