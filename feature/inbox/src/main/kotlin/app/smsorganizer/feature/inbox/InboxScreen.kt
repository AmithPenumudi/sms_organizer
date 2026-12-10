package app.smsorganizer.feature.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.designsystem.openInContactsApp
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.feature.inbox.components.ConversationRow

/**
 * The conversation list (FR-M6): newest first, names where the sender is saved.
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 * The three category tabs (FR-S2) arrive in phase 2.1 with the labels to fill
 * them.
 *
 * @param now the clock, passed in, so a screenshot of this screen says the same
 *   thing at every hour of the day (docs/03 §4).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    state: InboxUiState,
    onEvent: (InboxEvent) -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            InboxTopBar(
                onSearch = { onEvent(InboxEvent.Search) },
                onOpenBlocked = { onEvent(InboxEvent.OpenBlocked) },
            )
        },
        snackbarHost = { UndoDeleteBar(isOffered = state.isDeletePending, onEvent = onEvent) },
        floatingActionButton = {
            // The only way into the new-message screen from inside the app; the
            // other way in is a `SENDTO` from another app (FR-M8). Drawn in
            // every state, including the empty one: a phone with no messages
            // yet is exactly where a user wants to start one.
            FloatingActionButton(
                onClick = { onEvent(InboxEvent.ComposeNew) },
                modifier = Modifier.testTag(InboxTestTags.COMPOSE),
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.inbox_compose),
                )
            }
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
                ConversationList(
                    conversations = state.conversations,
                    onEvent = onEvent,
                    now = now,
                    modifier = Modifier.padding(insets),
                )
            }
        }
    }
}

/**
 * The conversations themselves, extracted from [InboxScreen] when the undo bar
 * took it past detekt's method length -- which is the right place to split it:
 * everything above is the frame the inbox is drawn in, and this is the inbox.
 */
@Composable
private fun ConversationList(
    conversations: List<ConversationSummary>,
    onEvent: (InboxEvent) -> Unit,
    now: Long,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(InboxTestTags.CONVERSATION_LIST),
        // Room under the last row for the button to float over. Without it the
        // newest-but-one conversation's time sits behind the button and cannot
        // be read at all, because a list that exactly fills the screen has
        // nothing to scroll.
        contentPadding = PaddingValues(bottom = LIST_BOTTOM_INSET),
    ) {
        // Keyed by thread id: without a key, a new message at the top
        // re-composes every row below it instead of moving them.
        items(items = conversations, key = { it.threadId }) { conversation ->
            ConversationListItem(conversation = conversation, onEvent = onEvent, now = now)
        }
    }
}

/**
 * One row and the menu its long press opens (step 1.6c).
 *
 * Whether the menu is open is `remember`ed here rather than held in
 * [InboxUiState]: it is one row's transient state, it means nothing after the
 * row leaves the screen, and putting it in the state would make opening a menu a
 * reason to re-emit the whole inbox. The *delete* that the menu asks for is the
 * ViewModel's, because that one outlives the row and the screen.
 *
 * `Box` so the menu is anchored to this row and not to the list: a
 * `DropdownMenu` positions itself against its parent, and in a `LazyColumn`'s
 * item that parent has to be something that exists. It adds no size of its own,
 * so the baselines of TC-UI-01 are unchanged by it.
 */
@Composable
private fun ConversationListItem(
    conversation: ConversationSummary,
    onEvent: (InboxEvent) -> Unit,
    now: Long,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Box {
        ConversationRow(
            conversation = conversation,
            timeLabel = formatConversationTimestamp(conversation.timestamp, now),
            onClick = { onEvent(InboxEvent.OpenConversation(conversation.threadId)) },
            onLongClick = { menuOpen = true },
            modifier = Modifier.testTag(InboxTestTags.conversationRow(conversation.threadId)),
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            // Above Delete, for the reason the step order in docs/06 §1.7 gives:
            // the destructive item goes last, where a mis-tap is least likely to
            // land on it. Absent entirely for a sender that cannot be a contact,
            // which in an Indian inbox is most of them (TC-CONT-02).
            conversation.contactTarget?.let { target ->
                ContactMenuItem(
                    target = target,
                    threadId = conversation.threadId,
                    onChosen = { menuOpen = false },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.inbox_delete)) },
                onClick = {
                    // Closed first, so the menu is not left hanging over the
                    // snackbar that answers the tap.
                    menuOpen = false
                    onEvent(
                        InboxEvent.DeleteConversation(
                            threadId = conversation.threadId,
                            // What this row is showing, which is what the user
                            // is deciding about: a message that arrives
                            // afterwards is measured against it (ADR-0009).
                            lastMessageAt = conversation.timestamp,
                        ),
                    )
                },
                modifier = Modifier.testTag(InboxTestTags.deleteConversation(conversation.threadId)),
            )
        }
    }
}

/**
 * The way into the contacts app from a row (FR-M17, TC-CONT-01), in whichever
 * of its two states this sender is in.
 *
 * The `when` is the whole decision this composable makes, and it makes it twice
 * over -- the words and the tag -- so that a test cannot match a node that says
 * one thing and does the other. *Which* state a sender is in was decided in
 * `core:domain` and arrives in [ConversationSummary.contactTarget].
 *
 * The hand-off is done here rather than sent up as an [InboxEvent], which is
 * this screen's one departure from "state in, events out" (docs/03 §2) and the
 * same one 1.7a made for the clipboard: nothing comes back from it, there is no
 * failure the user can act on and nothing to persist. What the user sees on
 * returning -- this row, with a name on it -- arrives through the inbox's own
 * `Flow`, because the contacts observer in `PhoneLookupContactRepository`
 * cleared the cache that was answering for this number.
 */
@Composable
private fun ContactMenuItem(
    target: ContactTarget,
    threadId: Long,
    onChosen: () -> Unit,
) {
    val context = LocalContext.current
    val (label, tag) =
        when (target) {
            is ContactTarget.Unsaved -> R.string.inbox_add_to_contacts to InboxTestTags.addToContacts(threadId)
            is ContactTarget.Saved -> R.string.inbox_open_contact to InboxTestTags.openContact(threadId)
        }

    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = {
            // Closed first, for 1.6c's reason: a menu left open hangs over
            // whatever answers the tap -- here, another app's screen.
            onChosen()
            openInContactsApp(context, target)
        },
        modifier = Modifier.testTag(tag),
    )
}

/**
 * The undo offer, for as long as the delete has not happened (step 1.6c).
 *
 * A `Snackbar` drawn from state rather than one shown through a
 * `SnackbarHostState`, because the thing that decides how long the offer stands
 * is the pending delete itself. A host's own duration would be a second timer
 * for the same window, and two timers for one window eventually disagree -- an
 * offer still on screen for a delete that has already happened, or gone from one
 * that has not.
 */
@Composable
private fun UndoDeleteBar(
    isOffered: Boolean,
    onEvent: (InboxEvent) -> Unit,
) {
    if (!isOffered) return

    Snackbar(
        modifier =
            Modifier
                .padding(SNACKBAR_MARGIN)
                .testTag(InboxTestTags.UNDO_BAR),
        action = {
            TextButton(
                onClick = { onEvent(InboxEvent.UndoDelete) },
                modifier = Modifier.testTag(InboxTestTags.UNDO),
            ) {
                Text(stringResource(R.string.inbox_undo))
            }
        },
    ) {
        Text(stringResource(R.string.inbox_conversation_deleted))
    }
}

/**
 * What the inbox is called, the way into search, and the way into the folders
 * that are not the inbox.
 *
 * The magnifying glass is in the bar rather than a field at the top of the
 * list, because a field in a scrolling list is either pinned there -- costing a
 * row's worth of every screen -- or gone the moment the user scrolls past it.
 *
 * Blocked is in the overflow and not an icon of its own: it is a place the user
 * goes once, to undo something, and the bar of the screen they are in all day
 * is not where that belongs. Settings will join it there in step 1.8 (docs/03
 * §1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxTopBar(
    onSearch: () -> Unit,
    onOpenBlocked: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.inbox_title)) },
        actions = {
            IconButton(
                onClick = onSearch,
                modifier = Modifier.testTag(InboxTestTags.SEARCH),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    // The only thing in this bar with no words of its own, so
                    // it carries the description TalkBack reads (TC-UI-03).
                    contentDescription = stringResource(R.string.inbox_search),
                )
            }

            InboxMenu(onOpenBlocked = onOpenBlocked)
        },
    )
}

/**
 * The overflow, and the one thing in it: the Blocked folder (FR-M12,
 * step 1.6d).
 *
 * The menu closes before the event goes up, so the user does not come back from
 * the folder to a menu they left open.
 */
@Composable
private fun InboxMenu(onOpenBlocked: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }

    IconButton(
        onClick = { expanded = true },
        modifier = Modifier.testTag(InboxTestTags.MENU),
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            // No words of its own, so it carries the description TalkBack reads
            // (TC-UI-03).
            contentDescription = stringResource(R.string.inbox_menu),
        )
    }

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_blocked)) },
            onClick = {
                expanded = false
                onOpenBlocked()
            },
            modifier = Modifier.testTag(InboxTestTags.BLOCKED),
        )
    }
}

@Composable
private fun Loading(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.inbox_loading)
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier =
                Modifier
                    .testTag(InboxTestTags.LOADING)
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
                .testTag(InboxTestTags.EMPTY),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.inbox_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.inbox_empty_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(name = "Inbox", showBackground = true)
@Composable
private fun InboxScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        InboxScreen(
            state =
                InboxUiState(
                    conversations =
                        listOf(
                            ConversationSummary(
                                threadId = 1,
                                displayName = "AX-HDFCBK-T",
                                snippet = "Rs.2,499.00 debited from a/c XX1234 on 04-12-26 to AMAZON.",
                                timestamp = PREVIEW_NOW - 20 * 60 * 1_000L,
                                isRead = false,
                            ),
                            ConversationSummary(
                                threadId = 2,
                                displayName = "Sakura",
                                snippet = "See you at 7",
                                timestamp = PREVIEW_NOW - 3 * 60 * 60 * 1_000L,
                                isRead = true,
                            ),
                        ),
                    isLoading = false,
                ),
            onEvent = {},
            now = PREVIEW_NOW,
        )
    }
}

/** 4 December 2026, 17:00 UTC, so the preview reads the same at any hour. */
private const val PREVIEW_NOW = 1_796_490_000_000L

/**
 * Enough for the new-message button and its margins, so the last conversation
 * can be scrolled out from under it.
 */
private val LIST_BOTTOM_INSET = 88.dp

/** What `SnackbarHost` would have put round the bar, now that nothing does. */
private val SNACKBAR_MARGIN = 12.dp
