package app.smsorganizer.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.feature.conversation.components.DaySeparator
import app.smsorganizer.feature.conversation.components.MessageBubble
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One conversation (FR-M6): its messages, oldest first, in bubbles under a
 * heading for each day.
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * The SIM badge and a delivered state are not here. Both need the subscription
 * and delivery-report work that step 1.4 owns, and a badge that always said
 * "SIM 1" would be worse than no badge at all.
 *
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
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val unknownSender = stringResource(R.string.conversation_unknown_sender)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        // A thread whose recipients are all gone still has to be
                        // openable, and still has to say something in the bar.
                        text = state.title.ifBlank { unknownSender },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(ConversationTestTags.BACK),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            // The only thing in this bar with no text of its
                            // own, so it carries the description TalkBack reads
                            // (TC-UI-03). AutoMirrored so it points the right
                            // way in a right-to-left locale.
                            contentDescription = stringResource(R.string.conversation_back),
                        )
                    }
                },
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
                    now = now,
                    zone = zone,
                    modifier = Modifier.padding(insets),
                )
            }
        }
    }
}

@Composable
private fun Messages(
    messages: List<Message>,
    now: Long,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val items = remember(messages, zone) { conversationItems(messages, zone) }
    val today = remember(now, zone) { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val listState = rememberLazyListState()

    // A thread opens at its newest message, the way the user left it. Keyed on
    // the count rather than the list, so a message arriving scrolls down but a
    // re-read that changes nothing does not yank the list from under a reader
    // who has scrolled up.
    LaunchedEffect(items.size) {
        if (items.isNotEmpty()) listState.scrollToItem(items.lastIndex)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().testTag(ConversationTestTags.MESSAGE_LIST),
    ) {
        items(
            count = items.size,
            // Stable keys, so a message arriving at the bottom moves the rows
            // above it instead of re-composing them.
            key = { index ->
                when (val item = items[index]) {
                    is ConversationItem.Day -> "day:${item.date}"
                    is ConversationItem.Bubble -> "message:${item.message.id}"
                }
            },
        ) { index ->
            when (val item = items[index]) {
                is ConversationItem.Day -> {
                    DaySeparator(label = dayLabel(item.date, today))
                }

                is ConversationItem.Bubble -> {
                    MessageBubble(
                        message = item.message,
                        timeLabel = bubbleTime(item.message.timestamp, zone),
                        isOutgoing = item.message.isOutgoing,
                        modifier = Modifier.testTag(ConversationTestTags.bubble(item.message.id)),
                    )
                }
            }
        }
    }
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
            now = PREVIEW_NOW,
            zone = ZoneId.of("UTC"),
        )
    }
}

/** 5 December 2026, 17:00 UTC, so the preview reads the same at any hour. */
private const val PREVIEW_NOW = 1_796_490_000_000L
private const val PREVIEW_TODAY = 1_796_472_900_000L
private const val PREVIEW_YESTERDAY = 1_796_415_000_000L
