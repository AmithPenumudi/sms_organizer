package app.smsorganizer.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.domain.maskOneTimeCode
import app.smsorganizer.core.model.BlockedConversation
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind

/**
 * The Blocked folder (FR-M12): the conversations the inbox is hiding, and the
 * only way back out of a block while there is no app database (docs/06 §1.6).
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * It is a list of *conversations* and not of keys, because that is what the
 * requirement promises -- the messages went somewhere and this is where -- and
 * because a row the user recognises is what makes Unblock a safe thing to tap.
 *
 * @param now the clock, passed in, so a screenshot of this screen says the same
 *   thing at every hour of the day (docs/03 §4).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedScreen(
    state: BlockedUiState,
    onEvent: (BlockedEvent) -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column {
                BlockedTopBar(onBack = { onEvent(BlockedEvent.Back) })
                // FR-S10: a blocked sender's preview can be a one-time code.
                CallWarningBanner()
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
                            .testTag(BlockedTestTags.BLOCKED_LIST),
                ) {
                    // Keyed by thread id, so unblocking a row moves the ones
                    // below it instead of re-composing them.
                    items(
                        items = state.conversations,
                        key = { it.conversation.threadId },
                    ) { blocked ->
                        BlockedRow(
                            blocked = blocked,
                            timeLabel = formatConversationTimestamp(blocked.conversation.timestamp, now),
                            onClick = { onEvent(BlockedEvent.OpenConversation(blocked.conversation.threadId)) },
                            onUnblock = { onEvent(BlockedEvent.Unblock(blocked.senders)) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlockedTopBar(onBack: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.blocked_title)) },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag(BlockedTestTags.BACK),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    // No words of its own, so it carries what TalkBack reads
                    // (TC-UI-03). AutoMirrored so it points the right way in a
                    // right-to-left locale.
                    contentDescription = stringResource(R.string.blocked_back),
                )
            }
        },
    )
}

/**
 * One blocked conversation: who it is with, the last thing they said, when, and
 * the way to let them back in.
 *
 * The row is tappable as well as the button, because the messages are still
 * there to read -- blocking hid them from the inbox, it did not delete them.
 *
 * @param timeLabel already formatted, so this stays a pure drawing function and
 *   a screenshot of it does not change with the clock.
 */
@Composable
private fun BlockedRow(
    blocked: BlockedConversation,
    timeLabel: String,
    onClick: () -> Unit,
    onUnblock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conversation = blocked.conversation

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                // docs/10 §5.2: 48 dp is the floor for anything tappable, and
                // heightIn rather than height because two lines of text at a
                // large font scale need more than that.
                .heightIn(min = 72.dp)
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp)
                .testTag(BlockedTestTags.row(conversation.threadId)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = conversation.displayName.ifBlank { stringResource(R.string.blocked_unknown_sender) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // An MMS with a picture and no caption leaves the provider's
            // snippet empty (docs/04 §2); the row still has to say that
            // something arrived.
            val preview =
                snippetShown(conversation.snippet).ifBlank { stringResource(R.string.blocked_attachment) }
            Text(
                // A draft's words alone read as something that was sent.
                text = if (conversation.isDraft) stringResource(R.string.blocked_draft_preview, preview) else preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        TextButton(
            onClick = onUnblock,
            modifier = Modifier.testTag(BlockedTestTags.unblock(conversation.threadId)),
        ) {
            Text(stringResource(R.string.blocked_unblock))
        }
    }
}

@Composable
private fun Loading(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.blocked_loading)
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier =
                Modifier
                    .testTag(BlockedTestTags.LOADING)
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
                .testTag(BlockedTestTags.EMPTY),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.blocked_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.blocked_empty_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(name = "Blocked", showBackground = true)
@Composable
private fun BlockedScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        BlockedScreen(
            state =
                BlockedUiState(
                    conversations =
                        listOf(
                            BlockedConversation(
                                conversation =
                                    ConversationSummary(
                                        threadId = 1,
                                        displayName = "VM-LOANXX-P",
                                        snippet = "Pre-approved personal loan of Rs.5,00,000. Apply now!",
                                        timestamp = PREVIEW_NOW - 40 * 60 * 1_000L,
                                        isRead = true,
                                    ),
                                senders = listOf(SenderBlockKey(SenderBlockKind.BRAND, "LOANXX")),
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

/** The preview, with its one-time code hidden while codes are being masked (FR-S11). */
@Composable
private fun snippetShown(snippet: String): String = if (LocalMaskOtp.current) maskOneTimeCode(snippet) else snippet
