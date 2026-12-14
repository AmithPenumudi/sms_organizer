package app.smsorganizer.feature.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.feature.inbox.components.ConversationRow
import app.smsorganizer.feature.inbox.components.SwipeToArchive

/** Wires [ArchivedViewModel] to [ArchivedScreen], like [InboxRoute]. */
@Composable
fun ArchivedRoute(
    viewModel: ArchivedViewModel,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ArchivedScreen(
        state = state,
        onBack = onBack,
        onOpenConversation = onOpenConversation,
        onUnarchive = viewModel::onUnarchive,
        onUndo = viewModel::onUndo,
        modifier = modifier,
    )
}

/**
 * The Archived folder (FR-M15, step 2.5a): newest first. A tap opens the conversation; a swipe
 * brings it back to the inbox, with an undo. A new message does the same without being asked
 * (TC-ARCH-02), which the empty state says so that nobody wonders where an archived thread went.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedScreen(
    state: ArchivedUiState,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onUnarchive: (Long) -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.archived_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(InboxTestTags.ARCHIVED_BACK)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.archived_back),
                        )
                    }
                },
            )
        },
        snackbarHost = {
            if (state.unarchived != null) {
                Snackbar(
                    modifier = Modifier.padding(16.dp).testTag(InboxTestTags.ARCHIVED_BAR),
                    action = {
                        TextButton(onClick = onUndo, modifier = Modifier.testTag(InboxTestTags.UNDO_ARCHIVE)) {
                            Text(stringResource(R.string.inbox_undo))
                        }
                    },
                ) {
                    Text(stringResource(R.string.archived_unarchived))
                }
            }
        },
    ) { insets ->
        if (state.isEmpty) {
            ArchivedEmpty(modifier = Modifier.padding(insets))
        } else {
            LazyColumn(
                modifier = Modifier.padding(insets).fillMaxSize().testTag(InboxTestTags.ARCHIVED_LIST),
            ) {
                items(items = state.conversations, key = { it.threadId }) { conversation ->
                    SwipeToArchive(enabled = true, onArchive = { onUnarchive(conversation.threadId) }) {
                        ConversationRow(
                            conversation = conversation,
                            timeLabel = formatConversationTimestamp(conversation.timestamp, now),
                            onClick = { onOpenConversation(conversation.threadId) },
                            onLongClick = {},
                            modifier = Modifier.testTag(InboxTestTags.conversationRow(conversation.threadId)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchivedEmpty(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp).testTag(InboxTestTags.ARCHIVED_EMPTY),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.archived_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.archived_empty_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
