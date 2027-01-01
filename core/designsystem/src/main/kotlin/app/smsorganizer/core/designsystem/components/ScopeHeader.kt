package app.smsorganizer.core.designsystem.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The label above a group of menu items saying **what that group acts on** (step 2.37,
 * docs/02 §4.4).
 *
 * Two menus need it and both had written it themselves: the conversation's overflow menu and
 * the inbox's selection menu each carried a private copy of this composable, character for
 * character, over a copy of the same two strings. The point of the header is that nobody blocks
 * a sender thinking they archived a thread, which is a promise about wording — and a promise
 * about wording kept in two places is one that drifts.
 *
 * **It takes a resolved `String`, not a `@StringRes Int`**, because one of its two callers needs
 * a *plural*: the inbox acts on however many conversations are selected, so its header is a
 * `pluralStringResource` and the conversation's is a plain one. A `@StringRes` parameter would
 * have forced the plural caller to resolve its own text anyway and then had two ways in.
 */
@Composable
fun ScopeHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
