package app.smsorganizer.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * The circle at the start of a conversation row: the sender's first character.
 *
 * No content description on purpose. The name it is drawn from is the next thing
 * in the row, so a description would make TalkBack read the sender twice
 * (NFR-7 is about what a screen reader says, not about labelling everything).
 *
 * A saved contact's photo (the other half of FR-M14) goes here when the image
 * loader arrives with MMS images in step 1.5; `ConversationSummary.photoUri`
 * already carries it.
 */
@Composable
fun ContactAvatar(
    name: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(AVATAR_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            // The first letter or digit, so a name that starts with punctuation
            // or a "+" still shows something. A DLT sender like AX-HDFCBK-T
            // therefore shows A, its operator prefix, not the brand -- picking
            // the brand letter out needs the sender parser, which lives in a
            // module the design system may not see (docs/03 §1).
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

private val AVATAR_SIZE = 40.dp
