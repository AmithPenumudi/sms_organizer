package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.model.Category
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.InboxUiState
import app.smsorganizer.feature.inbox.R

/**
 * The three tabs, each with its own unread count (FR-S2, TC-SCAN-02).
 *
 * A tab's label says its name and, in the same sentence, how many conversations
 * in it are unread -- TalkBack reads one thing, not a name and then a bare
 * number whose owner it has to guess. The badge is drawn only above zero.
 */
@Composable
internal fun InboxTabs(
    state: InboxUiState,
    onSelect: (Category) -> Unit,
    modifier: Modifier = Modifier,
) {
    PrimaryTabRow(
        selectedTabIndex = Category.entries.indexOf(state.tab),
        modifier = modifier.testTag(InboxTestTags.TAB_ROW),
    ) {
        Category.entries.forEach { category ->
            val unread = state.unread(category)
            val name = stringResource(category.titleRes())
            val described = if (unread > 0) stringResource(R.string.inbox_tab_unread, name, unread) else name
            Tab(
                selected = category == state.tab,
                onClick = { onSelect(category) },
                modifier =
                    Modifier
                        .testTag(InboxTestTags.tab(category))
                        .semantics { contentDescription = described },
                text = {
                    if (unread > 0) {
                        BadgedBox(
                            badge = {
                                Badge(modifier = Modifier.testTag(InboxTestTags.tabBadge(category))) {
                                    Text(unread.toString())
                                }
                            },
                        ) { Text(name) }
                    } else {
                        Text(name)
                    }
                },
            )
        }
    }
}

/** The scan's progress under the tabs (FR-S6, TC-SCAN-02): a bar and the numbers behind it. */
@Composable
internal fun ScanProgressBar(
    progress: ScanProgress,
    modifier: Modifier = Modifier,
) {
    val determinate = progress.total > 0
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(InboxTestTags.SCAN_PROGRESS),
    ) {
        Text(
            text =
                if (determinate) {
                    stringResource(R.string.inbox_scanning_progress, progress.processed, progress.total)
                } else {
                    stringResource(R.string.inbox_scanning)
                },
            style = MaterialTheme.typography.labelMedium,
        )
        if (determinate) {
            LinearProgressIndicator(
                progress = { (progress.processed.toFloat() / progress.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

private fun Category.titleRes(): Int =
    when (this) {
        Category.PERSONAL -> R.string.inbox_tab_personal
        Category.TRANSACTIONAL -> R.string.inbox_tab_transactions
        Category.PROMOTIONAL -> R.string.inbox_tab_promotions
    }
