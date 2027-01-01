package app.smsorganizer.feature.conversation.components

import android.text.format.Formatter
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R
import app.smsorganizer.feature.conversation.WaitingState

// The two pieces a bubble grows when its message is still at the carrier
// (step 1.5d-ii): the line that says so, and the button that asks for it. Their
// own file rather than part of `MessageBubble`, because a bubble is already the
// longest thing on this screen and these two are only ever reached through one
// `if`.

/**
 * What the bubble says about a message that has not arrived, and how big it is.
 *
 * The size is the carrier's own figure out of the push, and it is here so that
 * spending mobile data on a 2 MB photo is a choice the user makes rather than
 * one this app makes for them. `formatShortFileSize` is the platform's, so the
 * units are the ones the rest of the phone uses and are translated with it.
 *
 * No size on an expired message: how big something the carrier no longer has
 * would have been is not information.
 */
@Composable
internal fun waitingLabel(
    state: WaitingState,
    sizeBytes: Long?,
): String {
    val words =
        stringResource(
            when (state) {
                WaitingState.ASK -> R.string.conversation_mms_waiting
                WaitingState.FAILED -> R.string.conversation_mms_failed
                WaitingState.EXPIRED -> R.string.conversation_mms_expired
                WaitingState.UNSUPPORTED -> R.string.conversation_mms_unsupported
            },
        )
    val context = LocalContext.current
    val size =
        sizeBytes
            ?.takeIf { it > 0 && state != WaitingState.EXPIRED }
            ?.let { Formatter.formatShortFileSize(context, it) }

    return listOfNotNull(words, size).joinToString(SEPARATOR)
}

/**
 * Asks for the message again, or for the first time.
 *
 * Inside the bubble and under the words, not beside it: a word like "Download"
 * squeezed in beside a bubble wraps to "Downlo / ad". It still has to be a node
 * of its own for TalkBack, which is why the bubble's one description is cleared
 * on an inner column rather than on the bubble itself ([MessageBubble]).
 *
 * Nothing is drawn for [WaitingState.EXPIRED]: there is nothing left at the
 * carrier to fetch, and a button that cannot work is worse than no button.
 */
@Composable
internal fun ColumnScope.DownloadButton(
    state: WaitingState,
    messageId: Long,
    onDownload: () -> Unit,
) {
    if (state == WaitingState.EXPIRED || state == WaitingState.UNSUPPORTED) return

    TextButton(
        onClick = onDownload,
        // Flush with the words above it: a button indented by its own padding
        // reads as belonging to something else.
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        modifier =
            Modifier
                .align(Alignment.Start)
                .heightIn(min = MIN_TOUCH_TARGET)
                .testTag(ConversationTestTags.download(messageId)),
    ) {
        Text(
            text =
                stringResource(
                    if (state == WaitingState.FAILED) {
                        R.string.conversation_mms_try_again
                    } else {
                        R.string.conversation_mms_download
                    },
                ),
            // One line, because "Try again" inside a narrow bubble would
            // otherwise break across two and stop looking like a button.
            maxLines = 1,
        )
    }
}

/**
 * Between the words and the size. A middle dot rather than a comma, because
 * TalkBack reads the same string and "Not downloaded, 240 kB" would be one
 * sentence where these are two facts.
 */
private const val SEPARATOR = " \u00b7 "

/**
 * What a finger needs, which a `TextButton` stripped of its own padding no
 * longer has. 48 dp is the platform minimum and NFR-7's (TC-UI-03).
 */
private val MIN_TOUCH_TARGET = 48.dp
