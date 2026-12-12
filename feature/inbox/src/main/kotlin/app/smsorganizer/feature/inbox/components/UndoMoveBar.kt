package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.feature.inbox.InboxEvent
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.MovedNotice
import app.smsorganizer.feature.inbox.R

/**
 * The offer to take a move back (FR-S5, docs/10 §5.5: undo instead of a
 * confirmation). The move is already made; this is for as long as the offer
 * stands. Nothing is drawn when there is no move to offer.
 */
@Composable
internal fun UndoMoveBar(
    moved: MovedNotice?,
    onEvent: (InboxEvent) -> Unit,
) {
    if (moved == null) return

    Snackbar(
        modifier =
            Modifier
                .padding(16.dp)
                .testTag(InboxTestTags.MOVED_BAR),
        action = {
            TextButton(
                onClick = { onEvent(InboxEvent.UndoMove) },
                modifier = Modifier.testTag(InboxTestTags.UNDO_MOVE),
            ) {
                Text(stringResource(R.string.inbox_undo))
            }
        },
    ) {
        Text(stringResource(R.string.inbox_moved_to, stringResource(moved.to.tabNameRes())))
    }
}
