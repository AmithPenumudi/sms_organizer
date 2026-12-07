package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SearchResult
import app.smsorganizer.core.model.ref

/**
 * Search across every message, by what it says and who sent it (FR-M11,
 * TC-SRCH-01).
 *
 * Not a Flow, unlike every other read in this app. The inbox and a thread are
 * windows onto something that changes while they are open -- messages arrive,
 * contacts are renamed -- and a search is a question asked once: re-running a
 * `LIKE` over the whole provider every time an unrelated message lands would
 * reorder the list under the user's finger to no purpose. A message that arrives
 * after the search is found by searching again.
 *
 * A blank query is **not** a search for everything: it returns nothing, because
 * the first thing a search screen does is render with an empty field, and the
 * alternative is a full-table scan before the user has typed anything.
 *
 * What each row is called comes from [nameFor], the same rule the inbox and the
 * thread title use, so a result cannot name a person the thread it opens calls
 * somebody else.
 */
class Search(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
) {
    suspend operator fun invoke(query: String): List<SearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val matches = messages.search(trimmed)
        // One lookup per person rather than per result: a search for a bank's
        // name matches forty messages from one sender, and forty contact-provider
        // round trips is the N+1 read this app avoids everywhere else.
        val names = contacts.namesFor(matches.map { it.address })

        return matches.map { message ->
            SearchResult(
                threadId = message.threadId,
                ref = message.ref,
                // `getValue` and not a fallback: the names were asked for with
                // these very addresses, so a miss would be a bug rather than an
                // unsaved sender -- an unsaved sender is named by its address,
                // which for an Indian inbox is usually a DLT header and more use
                // than a number would be. A message with no address at all is
                // named with the empty string, and the screen owns what to draw.
                displayName = names.getValue(message.address),
                body = message.body,
                timestamp = message.timestamp,
            )
        }
    }
}
