package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.designsystem.OrganiseIcons
import app.smsorganizer.core.designsystem.components.ContactAvatar
import app.smsorganizer.core.domain.maskOneTimeCode
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.R

/**
 * One conversation in the inbox: who it is with, the last thing said, when, and
 * whether it has been read (FR-M6).
 *
 * @param timeLabel already formatted, so this stays a pure drawing function and
 *   a screenshot of it does not change with the clock.
 * @param onLongClick what a long press asks for: to start a selection (step 1.7d). A long
 *   press rather than a control of its own because the row has no room for one at font scale
 *   2.0 (TC-UI-01); the swipe is archive's (step 2.5a, `SwipeToArchive`).
 */
@Composable
fun ConversationRow(
    conversation: ConversationSummary,
    timeLabel: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                // docs/10 §5.2: 48 dp is the floor for anything tappable. A row
                // with two lines of text at a large font scale needs more than
                // that, which is why this is heightIn and not height.
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val name = conversation.displayName.ifBlank { stringResource(R.string.inbox_unknown_sender) }

        ContactAvatar(name = name)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (conversation.isRead) FontWeight.Normal else FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // An MMS with a picture and no caption leaves the provider's
            // snippet empty (docs/04 §2); the row still has to say that
            // something arrived.
            val preview =
                snippetShown(conversation.snippet).ifBlank { stringResource(R.string.inbox_attachment) }
            Text(
                // A draft's words alone read as something that was sent.
                text = if (conversation.isDraft) stringResource(R.string.inbox_draft_preview, preview) else preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // Two lines, not one: an OTP message's useful part is often at
                // the end of a long sentence.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Only when there is a mark: an empty row would still cost the column's gap in every row.
            if (conversation.isMuted || conversation.isPinned) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (conversation.isMuted) MuteMark()
                    if (conversation.isPinned) PinMark()
                }
            }
            UnreadMark(conversation)
        }
    }
}

/** A muted row's mark (FR-M19): the thread still counts its unread messages, it just does not announce them. */
@Composable
private fun MuteMark(modifier: Modifier = Modifier) {
    val muted = stringResource(R.string.inbox_muted)
    Icon(
        imageVector = OrganiseIcons.Muted,
        contentDescription = muted,
        modifier = modifier.size(16.dp).testTag(InboxTestTags.MUTE_ICON),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * How many messages are unread (FR-M19, step 2.5b): the **number** where the provider told us one,
 * and the dot where it did not -- a thread whose own flag says unread but whose count could not be
 * read (0) must still look unread. A muted thread's badge is drawn quietly: it is still counted, and
 * it is not asking for attention.
 */
@Composable
private fun UnreadMark(conversation: ConversationSummary) {
    when {
        conversation.unreadCount > 0 -> UnreadBadge(conversation.unreadCount, quiet = conversation.isMuted)
        !conversation.isRead -> UnreadDot()
    }
}

@Composable
private fun UnreadBadge(
    count: Int,
    quiet: Boolean,
) {
    val description = pluralStringResource(R.plurals.inbox_unread_count, count, count)
    Box(
        modifier =
            Modifier
                .heightIn(min = 20.dp)
                .widthIn(min = 20.dp)
                .clip(CircleShape)
                .background(if (quiet) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                .padding(horizontal = 6.dp)
                .semantics { contentDescription = description }
                .testTag(InboxTestTags.UNREAD_BADGE),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > MAX_SHOWN) "$MAX_SHOWN+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

private const val MAX_SHOWN = 99

/** A pinned row's mark (FR-M16). The one thing in the row with no text, so it carries the description. */
@Composable
private fun PinMark(modifier: Modifier = Modifier) {
    val pinned = stringResource(R.string.inbox_pinned)
    Icon(
        imageVector = OrganiseIcons.Pin,
        contentDescription = pinned,
        modifier = modifier.size(16.dp).testTag(InboxTestTags.PIN_ICON),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The unread marker. It is the one thing in the row with no text of its own, so
 * it carries the content description TalkBack reads (NFR-7, TC-UI-03).
 */
@Composable
private fun UnreadDot(modifier: Modifier = Modifier) {
    val unread = stringResource(R.string.inbox_unread)
    Box(
        modifier =
            modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .semantics { contentDescription = unread },
    )
}

/** The preview, with its one-time code hidden while codes are being masked (FR-S11). */
@Composable
private fun snippetShown(snippet: String): String = if (LocalMaskOtp.current) maskOneTimeCode(snippet) else snippet
