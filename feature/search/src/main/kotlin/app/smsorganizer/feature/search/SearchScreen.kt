package app.smsorganizer.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SearchResult
import app.smsorganizer.feature.search.components.SearchResultRow

/**
 * Search across every message, by what it says and who sent it (FR-M11,
 * TC-SRCH-01).
 *
 * Stateless, as docs/03 §2 requires: state in, events out, no ViewModel here.
 *
 * The field is the title bar. A screen whose only purpose is one question does
 * not need a heading saying so as well, and the room it saves is two more
 * results above the keyboard.
 *
 * @param now the clock, passed in, so a screenshot of this screen says the same
 *   thing at every hour of the day (docs/03 §4).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    onQueryChange: (String) -> Unit,
    onOpenResult: (SearchResult) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column {
                SearchBar(query = state.query, onQueryChange = onQueryChange, onBack = onBack)
                // FR-S10: a result's snippet can be a one-time code.
                CallWarningBanner()
            }
        },
    ) { insets ->
        when {
            state.isPrompting -> {
                Message(
                    title = stringResource(R.string.search_prompt),
                    explanation = stringResource(R.string.search_prompt_explanation),
                    tag = SearchTestTags.PROMPT,
                    modifier = Modifier.padding(insets),
                )
            }

            state.isEmpty -> {
                Message(
                    title = stringResource(R.string.search_empty),
                    explanation = stringResource(R.string.search_empty_explanation, state.query),
                    tag = SearchTestTags.EMPTY,
                    modifier = Modifier.padding(insets),
                )
            }

            else -> {
                LazyColumn(
                    modifier =
                        Modifier
                            .padding(insets)
                            .fillMaxSize()
                            .testTag(SearchTestTags.RESULTS),
                ) {
                    // Keyed by the kind as well as the id: both tables count
                    // `_id` from 1 (docs/04 §3), so an id alone is not unique
                    // within one list of results and Compose would reuse the
                    // wrong row. A string because a key has to be a value the
                    // list can save and restore, which a data class is not.
                    items(items = state.results, key = { "${it.ref.kind.name}:${it.ref.id}" }) { result ->
                        SearchResultRow(
                            result = result,
                            timeLabel = formatConversationTimestamp(result.timestamp, now),
                            onClick = { onOpenResult(result) },
                            modifier = Modifier.testTag(SearchTestTags.result(result.ref)),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The field, the way back, and the way to empty the field.
 *
 * The cross is drawn only once there is something to clear: a cross beside an
 * empty field is a control that does nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
) {
    TopAppBar(
        title = { SearchField(query = query, onQueryChange = onQueryChange) },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag(SearchTestTags.BACK),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    // AutoMirrored so it points the right way in a right-to-left
                    // locale, and described because it has no words of its own
                    // (TC-UI-03).
                    contentDescription = stringResource(R.string.search_back),
                )
            }
        },
        actions = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag(SearchTestTags.CLEAR),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.search_clear),
                    )
                }
            }
        },
    )
}

/**
 * The field, drawn as part of the bar rather than as a box inside it: its own
 * container colour and indicator lines would otherwise put a second frame
 * around something already framed.
 */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(SearchTestTags.FIELD),
        placeholder = { Text(stringResource(R.string.search_hint)) },
        // One line: a search is one line, and a pasted message with newlines in
        // it would otherwise grow the bar over the results.
        singleLine = true,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
    )
}

/**
 * The two states that are not a list: nothing typed, and nothing found. One
 * composable because they differ only in their words, and the difference that
 * matters is that they are *not* the same state -- a screen that says "no
 * messages found" before the user has typed anything is telling them something
 * untrue about their phone.
 */
@Composable
private fun Message(
    title: String,
    explanation: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(32.dp)
                .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = explanation,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(name = "Search", showBackground = true)
@Composable
private fun SearchScreenPreview() {
    SmsOrganizerTheme(dynamicColor = false) {
        SearchScreen(
            state =
                SearchUiState(
                    query = "keys",
                    searched = "keys",
                    results =
                        listOf(
                            SearchResult(
                                threadId = 1,
                                ref = MessageRef(id = 12, kind = MessageKind.SMS),
                                displayName = "Sakura",
                                body = "The keys are with the guard",
                                timestamp = PREVIEW_NOW - 20 * 60 * 1_000L,
                            ),
                            SearchResult(
                                threadId = 2,
                                ref = MessageRef(id = 3, kind = MessageKind.MMS),
                                displayName = "+919876500001",
                                body = "Here are the keys to the flat",
                                timestamp = PREVIEW_NOW - 3 * 60 * 60 * 1_000L,
                            ),
                        ),
                ),
            onQueryChange = {},
            onOpenResult = {},
            onBack = {},
            now = PREVIEW_NOW,
        )
    }
}

/** 4 December 2026, 17:00 UTC, so the preview reads the same at any hour. */
private const val PREVIEW_NOW = 1_796_490_000_000L
