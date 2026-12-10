package app.smsorganizer.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.components.MessageComposer
import app.smsorganizer.core.designsystem.copyToClipboard
import app.smsorganizer.core.designsystem.openInContactsApp
import app.smsorganizer.core.domain.holdsOneTimeCode
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Sim
import app.smsorganizer.core.model.ref
import app.smsorganizer.feature.conversation.components.DaySeparator
import app.smsorganizer.feature.conversation.components.MessageBubble
import app.smsorganizer.feature.conversation.components.MessageDetailsDialog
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
 * @param openAt the message to open the thread at, when the user arrived from a
 *   search result rather than from the inbox (TC-SRCH-01). Null opens the
 *   thread at its newest message, which is how it is reached every other way.
 * @param now the clock, passed in, so that "Today" means the same thing in a
 *   screenshot as it did when the baseline was recorded (docs/03 §4).
 * @param zone the time zone the day headings are worked out in. Which calendar
 *   day a message falls in is the one thing on this screen that depends on it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    state: ConversationUiState,
    onBack: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
    modifier: Modifier = Modifier,
    openAt: MessageRef? = null,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            ConversationTopBar(
                title = state.title,
                contactTarget = state.contactTarget,
                onBack = onBack,
            )
        },
        bottomBar = {
            MessageComposer(
                draft = state.draft,
                canSend = state.canSend,
                sims = state.sims,
                selectedSim = state.sendingSim,
                onDraftChange = onDraftChange,
                onSelectSim = onSelectSim,
                onSend = onSend,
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
                    openAt = openAt,
                    now = now,
                    zone = zone,
                    onRetry = onRetry,
                    onDownload = onDownload,
                    modifier = Modifier.padding(insets),
                )
            }
        }
    }
}

/**
 * Who the thread is with, the way out of it, and what the contacts app can be
 * asked about them.
 *
 * @param title the resolved name or number, which may be blank: a thread whose
 *   recipients have all been deleted from contacts still has to be openable, and
 *   still has to say something in the bar.
 * @param contactTarget FR-M17's conversation-level entry point, or null when
 *   there is nothing to offer. **The app bar and not the bubbles' long-press
 *   menu**, which is where 1.7a's per-message actions live and where 1.7b's
 *   Forward is going: this one is about the *sender*, not about a message, and
 *   an item that did the same thing from whichever bubble it was opened on would
 *   be saying so in the wrong place. It is also the one place in this screen
 *   that is about the thread as a whole, which is what the bar is for.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationTopBar(
    title: String,
    contactTarget: ContactTarget?,
    onBack: () -> Unit,
) {
    val unknownSender = stringResource(R.string.conversation_unknown_sender)

    TopAppBar(
        title = {
            Text(
                text = title.ifBlank { unknownSender },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = { contactTarget?.let { target -> ContactAction(target) } },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag(ConversationTestTags.BACK),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    // The only thing in this bar with no text of its own, so it
                    // carries the description TalkBack reads (TC-UI-03).
                    // AutoMirrored so it points the right way in a
                    // right-to-left locale.
                    contentDescription = stringResource(R.string.conversation_back),
                )
            }
        },
    )
}

@Composable
private fun Messages(
    messages: List<Message>,
    sims: List<Sim>,
    senderNames: Map<String, String>,
    openAt: MessageRef?,
    now: Long,
    zone: ZoneId,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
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
                        now = now,
                        zone = zone,
                        onRetry = onRetry,
                        onDownload = onDownload,
                    )
                }
            }
        }
    }
}

/**
 * One bubble, the menu its long press opens, and the details that menu can ask
 * for (step 1.7a).
 *
 * Whether the menu is open, and whether the details are, is `remember`ed here
 * rather than held in [ConversationUiState] -- the same decision the inbox made
 * for its own long-press menu in 1.6c, for the same two reasons: it is one
 * row's transient state that means nothing once the row scrolls away, and
 * putting it in the state would make opening a menu a reason to re-emit the
 * whole thread.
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
 * `Box` so the menu is anchored to this bubble and not to the list, which is
 * what a `DropdownMenu` positions itself against (step 1.6c).
 */
@Composable
private fun MessageRow(
    message: Message,
    sims: List<Sim>,
    senderNames: Map<String, String>,
    now: Long,
    zone: ZoneId,
    onRetry: (Long) -> Unit,
    onDownload: (Long) -> Unit,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }

    Box {
        MessageBubble(
            message = message,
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
            waitingState = message.waitingState(now),
            onDownload = { onDownload(message.id) },
            onShowActions = { menuOpen = true },
        )

        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_copy)) },
                onClick = {
                    // Closed first, for 1.6c's reason: a menu left open hangs
                    // over whatever answers the tap.
                    menuOpen = false
                    // Exactly the body. Not the body with the sender in front
                    // of it, not with the time after it, and not trimmed --
                    // what the user asked to copy is the message (TC-FWD-02).
                    copyToClipboard(
                        context = context,
                        text = message.body,
                        isSensitive = holdsOneTimeCode(message.body),
                    )
                },
                modifier = Modifier.testTag(ConversationTestTags.copy(message.kind, message.id)),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_details)) },
                onClick = {
                    menuOpen = false
                    detailsOpen = true
                },
                modifier = Modifier.testTag(ConversationTestTags.details(message.kind, message.id)),
            )
        }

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
 * The app bar's one action: save this number, or look at the contact it already
 * has (FR-M17, TC-CONT-01).
 *
 * The `when` decides the words and the tag together, so a test cannot match a
 * button that says one thing and sends the other intent. Which state the sender
 * is in was settled in `core:domain` (`contactTargetFor`).
 *
 * The same glyph in both states, because `material-icons-core` has no
 * "add person" and the extended set is some two thousand icons for this one.
 * What distinguishes them is the label, which is also what TalkBack reads
 * (TC-UI-03) -- an icon button has no words of its own.
 *
 * The hand-off is done here rather than through the ViewModel, which is the
 * same departure 1.7a made for the clipboard and for the same reasons: nothing
 * comes back from another app's screen, there is no failure the user can act on,
 * and nothing to persist. The name appearing afterwards is the contacts
 * observer's doing, through this screen's ordinary `Flow`.
 */
@Composable
private fun ContactAction(target: ContactTarget) {
    val context = LocalContext.current
    val (label, tag) =
        when (target) {
            is ContactTarget.Unsaved ->
                R.string.conversation_add_to_contacts to ConversationTestTags.ADD_TO_CONTACTS
            is ContactTarget.Saved ->
                R.string.conversation_open_contact to ConversationTestTags.OPEN_CONTACT
        }

    IconButton(
        onClick = { openInContactsApp(context, target) },
        modifier = Modifier.testTag(tag),
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = stringResource(label),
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
