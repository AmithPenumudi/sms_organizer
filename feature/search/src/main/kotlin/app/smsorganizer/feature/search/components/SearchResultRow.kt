package app.smsorganizer.feature.search.components

import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.smsorganizer.core.designsystem.LocalMaskOtp
import app.smsorganizer.core.domain.maskOneTimeCode
import app.smsorganizer.core.model.SearchResult
import app.smsorganizer.feature.search.R

/**
 * One match: who it is from, what it says, and when (FR-M11).
 *
 * The whole row is the target, not the words in it, because a row is what a
 * finger aims at -- and a `ListItem` gives TalkBack the three lines as one node
 * with one action, so a swipe moves to the next result rather than through the
 * parts of this one.
 *
 * Two lines of the message and no more: a transactional SMS is four lines of
 * account numbers, and a list of them at four lines each shows three results on
 * a screen. Which part matched is not highlighted -- that needs the match's
 * offsets, which a `LIKE` does not return (docs/04 §7).
 */
@Composable
internal fun SearchResultRow(
    result: SearchResult,
    timeLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        modifier = modifier.clickable(onClick = onClick),
        supportingContent = {
            val body = if (LocalMaskOtp.current) maskOneTimeCode(result.body) else result.body
            Text(
                // A draft's words alone read as something that was sent.
                text = if (result.isDraft) stringResource(R.string.search_draft_preview, body) else body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        },
    ) {
        Text(
            text = result.displayName,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
