package app.smsorganizer.feature.inbox.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
    // Scrollable and not a fixed three-way split: at a phone's width a fixed tab
    // is 107 dp, and "Transactions" wraps mid-word -- worse at font scale 2.0
    // (NFR-7). Each tab takes the width its own label needs; at a large scale the
    // last one is a scroll away, which is a better failure than a broken word.
    PrimaryScrollableTabRow(
        selectedTabIndex = Category.entries.indexOf(state.tab),
        modifier = modifier.testTag(InboxTestTags.TAB_ROW),
        edgePadding = 8.dp,
    ) {
        Category.entries.forEach { category ->
            val unread = state.unread(category)
            val name = stringResource(category.titleRes())
            val described =
                if (unread >
                    0
                ) {
                    pluralStringResource(R.plurals.inbox_tab_unread, unread, name, unread)
                } else {
                    name
                }
            Tab(
                selected = category == state.tab,
                onClick = { onSelect(category) },
                modifier =
                    Modifier
                        .testTag(InboxTestTags.tab(category))
                        .semantics { contentDescription = described },
                text = {
                    // The count sits after the name, in the row, and not as a
                    // `BadgedBox` over its corner: that drew the badge on top of
                    // the label's last letter at a phone's width.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Never shortened, never wrapped: the row scrolls instead.
                        Text(name, maxLines = 1, softWrap = false)
                        if (unread > 0) {
                            Badge(modifier = Modifier.testTag(InboxTestTags.tabBadge(category))) {
                                Text(unread.toString())
                            }
                        }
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

/** One tab with nothing in it while another has something (step 2.2b). */
@Composable
internal fun EmptyTab(
    tab: Category,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(32.dp)
                .testTag(InboxTestTags.EMPTY_TAB),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text =
                stringResource(
                    R.string.inbox_empty_tab,
                    stringResource(tab.titleRes()),
                ),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

internal fun Category.tabNameRes(): Int = titleRes()

private fun Category.titleRes(): Int =
    when (this) {
        Category.PERSONAL -> R.string.inbox_tab_personal
        Category.TRANSACTIONAL -> R.string.inbox_tab_transactions
        Category.PROMOTIONAL -> R.string.inbox_tab_promotions
    }
