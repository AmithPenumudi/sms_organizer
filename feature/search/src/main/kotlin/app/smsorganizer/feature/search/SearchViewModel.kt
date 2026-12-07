package app.smsorganizer.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.Search
import app.smsorganizer.core.model.SearchResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * Holds the search screen's state (docs/03 §2).
 *
 * Two flows rather than one, because the field and the results move at
 * different speeds. What was typed is state immediately -- a field that lags a
 * finger is unusable -- while the provider is only asked once the typing stops
 * for [TYPING_DEBOUNCE_MS]. Without that pause, "debited" is seven `LIKE` scans
 * of the whole message store, six of whose answers nobody ever sees.
 *
 * `mapLatest`, so the one in flight when another keystroke lands is cancelled:
 * the user has moved on, and a slow answer arriving after a newer one would put
 * the wrong list under the query that is on screen.
 *
 * @param initialQuery what the screen opens with, which is the `query` argument
 *   docs/03 §3.4 gives the route. Nothing passes one yet -- the inbox opens an
 *   empty field -- and it is here because the route has it and a second entry
 *   point (a sender's name from a conversation, say) needs no new plumbing.
 */
class SearchViewModel(
    private val search: Search,
    initialQuery: String = "",
) : ViewModel() {
    private val typed = MutableStateFlow(initialQuery)

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<SearchUiState> =
        typed
            .debounce(TYPING_DEBOUNCE_MS)
            .distinctUntilChanged()
            .mapLatest { query -> Answer(query = query, results = search(query)) }
            // So the field works before the first search has run. `debounce`
            // waits for quiet before emitting anything at all, and `combine`
            // waits for both sides, so without this the first letter typed
            // would not appear for a quarter of a second.
            .onStart { emit(Answer()) }
            .combine(typed) { answer, query ->
                SearchUiState(query = query, results = answer.results, searched = answer.query)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
                initialValue = SearchUiState(query = initialQuery),
            )

    fun onQueryChange(query: String) {
        typed.value = query
    }

    /** A list of matches and the query it answers, which the screen needs both of. */
    private data class Answer(
        val query: String = "",
        val results: List<SearchResult> = emptyList(),
    )

    private companion object {
        /**
         * Long enough to cover the gap between two keystrokes and short enough
         * that a search feels like it happens as you type. A provider-direct
         * `LIKE` over ~50,000 messages (docs/04 §7) is what is being spared.
         */
        const val TYPING_DEBOUNCE_MS = 250L

        /** The same grace period as the inbox's, for the same reason (docs/03 §3.3). */
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
