package app.smsorganizer.feature.inbox

import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.designsystem.openInContactsApp
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.feature.inbox.components.ConversationRow
import app.smsorganizer.feature.inbox.components.EmptyTab
import app.smsorganizer.feature.inbox.components.InboxTabs
import app.smsorganizer.feature.inbox.components.ScanProgressBar
import app.smsorganizer.feature.inbox.components.SelectionTopBar
import app.smsorganizer.feature.inbox.components.SwipeToArchive
import app.smsorganizer.feature.inbox.components.UndoArchiveBar
import app.smsorganizer.feature.inbox.components.UndoMoveBar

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
    // TC-SEL-04: back out of selection mode, not out of the inbox. Enabled only
    // while something is selected, so back is the system's again the moment the
    // selection is empty -- a handler left on would trap the user on this
    // screen.
    BackHandler(enabled = state.isSelecting) { onEvent(InboxEvent.ClearSelection) }

    // Tells the platform when this screen is usable: the first frame is the spinner, so `am start -W` stops there and
    // says nothing about when conversations appear. With this, logcat's "Fully drawn" line (and Macrobenchmark's
    // startup metrics) time the inbox itself. Diagnostic only: it changes nothing the user sees.
    ReportDrawnWhen { !state.isLoading }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column {
                InboxHeader(state = state, onEvent = onEvent)
                // FR-S10: a row's preview can be a one-time code.
                CallWarningBanner()
            }
        },
        snackbarHost = {
            UndoDeleteBar(count = state.pendingCount, onEvent = onEvent)
            UndoMoveBar(moved = state.moved, onEvent = onEvent)
            UndoArchiveBar(archived = state.archived, onEvent = onEvent)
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

            state.isTabEmpty -> {
                EmptyTab(tab = state.tab, modifier = Modifier.padding(insets))
            }

            else -> {
                ConversationList(
                    conversations = state.conversations,
                    selected = state.selected,
                    isSelecting = state.isSelecting,
                    onEvent = onEvent,
                    now = now,
                    modifier = Modifier.padding(insets),
                )
            }
        }
    }
}

/**
 * Everything above the list: the bar, the tabs and the scan's progress. Extracted
 * from [InboxScreen] for the reason [ConversationList] was -- everything in here
 * is the frame the inbox is drawn in.
 */
@Composable
private fun InboxHeader(
    state: InboxUiState,
    onEvent: (InboxEvent) -> Unit,
) {
    val context = LocalContext.current
    Column {
        // Two bars and never both: in selection mode a tap on a row does
        // something other than open it, and the bar is what says so.
        if (state.isSelecting) {
            SelectionTopBar(
                count = state.selected.size,
                onClearSelection = { onEvent(InboxEvent.ClearSelection) },
                onDeleteSelected = { onEvent(InboxEvent.DeleteSelected) },
                onMarkSelectedRead = { onEvent(InboxEvent.MarkSelectedRead) },
                onMarkSelectedUnread = { onEvent(InboxEvent.MarkSelectedUnread) },
                onArchiveSelected = { onEvent(InboxEvent.ArchiveSelected) },
                pinned = state.selectionPinned,
                onPinSelected = { onEvent(InboxEvent.PinSelected) },
                muted = state.selectionMuted,
                onMuteSelected = { onEvent(InboxEvent.MuteSelected) },
                moveTargets = if (state.canMoveSelection) Category.entries.filter { it != state.tab } else emptyList(),
                onMoveSelected = { onEvent(InboxEvent.MoveSelected(it)) },
                contact = state.selectionContact,
                // The contacts app is opened here, as the thread does it (step 1.7c): nothing comes back.
                onContact = {
                    openInContactsApp(context, it)
                    onEvent(InboxEvent.ClearSelection)
                },
            )
        } else {
            InboxTopBar(
                onSearch = { onEvent(InboxEvent.Search) },
                onOpenBlocked = { onEvent(InboxEvent.OpenBlocked) },
                onMarkEverythingRead = { onEvent(InboxEvent.MarkEverythingRead) },
                onOpenSettings = { onEvent(InboxEvent.OpenSettings) },
                onOpenArchived = { onEvent(InboxEvent.OpenArchived) },
                onOpenScheduled = { onEvent(InboxEvent.OpenScheduled) },
            )
        }
        // Not in the loading state: three tabs over a spinner say there is
        // something to choose between.
        if (!state.isLoading) {
            InboxTabs(state = state, onSelect = { onEvent(InboxEvent.SelectTab(it)) })
            state.scan?.let { ScanProgressBar(progress = it) }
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
    selected: Set<Long>,
    isSelecting: Boolean,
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
            ConversationListItem(
                conversation = conversation,
                isSelected = conversation.threadId in selected,
                isSelecting = isSelecting,
                onEvent = onEvent,
                now = now,
            )
        }
    }
}

/**
 * One row, and what a press on it means (steps 1.6c, 1.7d).
 *
 * **A long press starts a selection**, which is the convention `docs/06` §1.7
 * states for a bubble and the same one here. It replaced a one-item
 * long-press menu whose only entry was Delete: with selection mode a long
 * press cannot mean two things, and "select this, tap the bin" is the same two
 * gestures the menu took. Deleting one conversation is now a selection of one,
 * by one code path instead of two.
 *
 * A tap opens the conversation, unless a selection is live -- then it adds to
 * it or takes away from it, which is what makes selecting three rows three taps
 * rather than three long presses.
 */
@Composable
private fun ConversationListItem(
    conversation: ConversationSummary,
    isSelected: Boolean,
    isSelecting: Boolean,
    onEvent: (InboxEvent) -> Unit,
    now: Long,
) {
    SwipeToArchive(
        enabled = !isSelecting,
        onArchive = { onEvent(InboxEvent.ArchiveRow(conversation.threadId)) },
    ) {
        ConversationRow(
            conversation = conversation,
            timeLabel = formatConversationTimestamp(conversation.timestamp, now),
            onClick = {
                if (isSelecting) {
                    onEvent(InboxEvent.ToggleSelection(conversation.threadId))
                } else {
                    onEvent(InboxEvent.OpenConversation(conversation.threadId))
                }
            },
            onLongClick = { onEvent(InboxEvent.ToggleSelection(conversation.threadId)) },
            modifier =
                Modifier
                    .testTag(InboxTestTags.conversationRow(conversation.threadId))
                    // `selected` and not only a colour: TalkBack says "selected"
                    // for it, and a tint alone is invisible to a screen reader and
                    // to anyone who cannot tell these two greys apart (TC-UI-03).
                    .semantics { selected = isSelected }
                    .then(
                        if (isSelected) {
                            Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                        } else {
                            Modifier
                        },
                    ),
        )
    }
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
    count: Int,
    onEvent: (InboxEvent) -> Unit,
) {
    if (count <= 0) return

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
        Text(pluralStringResource(R.plurals.inbox_conversation_deleted, count, count))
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
 * is not where that belongs. Settings sits beside it for the same reason
 * (docs/03 §1): step 1.8 built the screen and registered the route but left the
 * way in, because this module was being rewritten for selection mode at the
 * time, and one `DropdownMenuItem` here is cheaper than a conflict in a file
 * two steps are editing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxTopBar(
    onSearch: () -> Unit,
    onOpenBlocked: () -> Unit,
    onMarkEverythingRead: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenScheduled: () -> Unit,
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

            InboxMenu(
                onOpenBlocked = onOpenBlocked,
                onMarkEverythingRead = onMarkEverythingRead,
                onOpenSettings = onOpenSettings,
                onOpenArchived = onOpenArchived,
                onOpenScheduled = onOpenScheduled,
            )
        },
    )
}

/**
 * The overflow: the Blocked folder (FR-M12, step 1.6d), *Mark everything read*
 * (FR-M18, step 1.7d) and Settings (FR-U1, step 1.8).
 *
 * The menu closes before the event goes up, so the user does not come back from
 * the folder to a menu they left open.
 *
 * Settings is last because it is the one that leaves this feature entirely, and
 * the only one of the three that is not about messages.
 */
@Composable
private fun InboxMenu(
    onOpenBlocked: () -> Unit,
    onMarkEverythingRead: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenScheduled: () -> Unit,
) {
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
            text = { Text(stringResource(R.string.inbox_archived_folder)) },
            onClick = {
                expanded = false
                onOpenArchived()
            },
            modifier = Modifier.testTag(InboxTestTags.ARCHIVED),
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_scheduled_folder)) },
            onClick = {
                expanded = false
                onOpenScheduled()
            },
            modifier = Modifier.testTag(InboxTestTags.SCHEDULED),
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_blocked)) },
            onClick = {
                expanded = false
                onOpenBlocked()
            },
            modifier = Modifier.testTag(InboxTestTags.BLOCKED),
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_mark_everything_read)) },
            onClick = {
                expanded = false
                onMarkEverythingRead()
            },
            modifier = Modifier.testTag(InboxTestTags.MARK_EVERYTHING_READ),
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_settings)) },
            onClick = {
                expanded = false
                onOpenSettings()
            },
            modifier = Modifier.testTag(InboxTestTags.SETTINGS),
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
