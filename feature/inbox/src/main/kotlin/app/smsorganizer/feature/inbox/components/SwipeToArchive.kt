package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.OrganiseIcons

/**
 * Swipe a row to archive it (FR-M15, TC-ARCH-03): the gesture 1.6c kept free for it.
 * One direction only -- start to end -- because a swipe that meant two things would have to be
 * told apart from the other by a user who is mid-gesture.
 *
 * **The row always snaps back**, which is what makes a failed write safe: the swipe asks, the
 * row leaves the list when the archive has actually been written, and a write that failed leaves
 * the row where it was. Confirming the dismissal would leave it off screen on a screen that
 * never heard the answer.
 *
 * @param enabled false while a selection is live, when a drag must not archive a row the user is
 *   in the middle of choosing.
 */
@Composable
internal fun SwipeToArchive(
    enabled: Boolean,
    onArchive: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val latest by rememberUpdatedState(onArchive)
    val state = rememberSwipeToDismissBoxState()
    // Ask, then put the row back: it leaves the list when the archive has been written. `snapTo`, not
    // `reset()`: the latter left the row dragged off screen (the S4 mutant, which removed it, survived).
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.StartToEnd) {
            latest()
            state.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = enabled,
        enableDismissFromEndToStart = false,
        backgroundContent = {
            // Only while the row is being dragged: the background sits behind the content and
            // shows through anything translucent, so drawn at rest it tints every row (found by
            // the inbox baselines, which changed in every row when this was first wired).
            if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Icon(imageVector = OrganiseIcons.Archive, contentDescription = null)
                }
            }
        },
        content = { Box(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) { content() } },
    )
}
