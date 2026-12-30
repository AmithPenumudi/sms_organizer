package app.smsorganizer.feature.conversation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow

/**
 * Height lost or gained (the keyboard, a draft growing to a second line) comes off the top of the thread, not the
 * bottom. A `LazyColumn` holds on to its first row, which would slide the newest messages under the composer.
 */
@Composable
internal fun KeepBottomInPlace(listState: LazyListState) {
    LaunchedEffect(listState) {
        var previous = 0
        snapshotFlow { listState.layoutInfo.viewportSize.height }.collect { height ->
            // Height gained at the end of the thread needs nothing: the list has already filled it from above.
            if (previous > 0 && (height < previous || listState.canScrollForward)) {
                listState.dispatchRawDelta((previous - height).toFloat())
            }
            previous = height
        }
    }
}
