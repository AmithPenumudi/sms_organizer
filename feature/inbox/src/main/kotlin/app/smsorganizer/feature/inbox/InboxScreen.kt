package app.smsorganizer.feature.inbox

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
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
                LazyColumn(
                    modifier =
                        Modifier
                            .padding(insets)
                            .fillMaxSize()
                            .testTag(InboxTestTags.CONVERSATION_LIST),
                    // Room under the last row for the button to float over.
                    // Without it the newest-but-one conversation's time sits
                    // behind the button and cannot be read at all, because a
                    // list that exactly fills the screen has nothing to scroll.
                    contentPadding = PaddingValues(bottom = LIST_BOTTOM_INSET),
                ) {
                    // Keyed by thread id: without a key, a new message at the top
                    // re-composes every row below it instead of moving them.
                    items(items = state.conversations, key = { it.threadId }) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            timeLabel = formatConversationTimestamp(conversation.timestamp, now),
                            onClick = { onEvent(InboxEvent.OpenConversation(conversation.threadId)) },
                            modifier = Modifier.testTag(InboxTestTags.conversationRow(conversation.threadId)),
                        )
                    }
                }
            }
        }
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
