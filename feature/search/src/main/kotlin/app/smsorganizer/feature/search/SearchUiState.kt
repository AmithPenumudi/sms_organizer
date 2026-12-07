package app.smsorganizer.feature.search

import app.smsorganizer.core.model.SearchResult

/**
 * Immutable state of the search screen (docs/03 §2).
 *
 * @param query what is in the field right now, which is what the user typed and
 *   not what has been searched for: the field has to keep up with a finger, and
 *   the provider is only asked once the typing stops.
 * @param results the matches, newest first, as the repository ordered them.
 * @param searched the query [results] answer. It lags [query] while the user is
 *   still typing, and that gap is the whole reason it is here: without it the
 *   screen would read an empty [results] as "nothing matches" and flash that
 *   under every word as it is being typed.
 */
data class SearchUiState(
    val query: String = "",
    val results: List<SearchResult> = emptyList(),
    val searched: String = "",
) {
    /** Nothing typed yet, which is not the same as nothing found. */
    val isPrompting: Boolean get() = query.isBlank()

    /** Searched for, and there is nothing. */
    val isEmpty: Boolean get() = !isPrompting && results.isEmpty() && searched.trim() == query.trim()
}
