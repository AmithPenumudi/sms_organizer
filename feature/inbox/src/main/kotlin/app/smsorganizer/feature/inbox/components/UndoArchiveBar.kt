package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.feature.inbox.ArchivedNotice
import app.smsorganizer.feature.inbox.InboxEvent
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.R

/**
 * The offer to take an archive back (TC-ARCH-03, docs/10 §5.5). The archive is already made; this
 * is for as long as the offer stands. Nothing is drawn when there is none.
 */
@Composable
internal fun UndoArchiveBar(
    archived: ArchivedNotice?,
    onEvent: (InboxEvent) -> Unit,
) {
    if (archived == null) return

    Snackbar(
        modifier =
            Modifier
                .padding(16.dp)
                .testTag(InboxTestTags.ARCHIVED_BAR),
        action = {
            TextButton(
                onClick = { onEvent(InboxEvent.UndoArchive) },
                modifier = Modifier.testTag(InboxTestTags.UNDO_ARCHIVE),
            ) {
                Text(stringResource(R.string.inbox_undo))
            }
        },
    ) {
        Text(pluralStringResource(R.plurals.inbox_conversation_archived, archived.count, archived.count))
    }
}
