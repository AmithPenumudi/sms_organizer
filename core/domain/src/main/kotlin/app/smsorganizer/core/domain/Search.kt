package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.SearchResult
import app.smsorganizer.core.model.ref

/**
 * Search across every message, by what it says, who sent it, and the name the
 * sender is saved under (FR-M11, TC-SRCH-01, TC-SRCH-04).
 *
 * Two providers, in opposite directions. The message store is asked what
 * contains the query; the contacts provider is asked which numbers answer to it
 * as a *name*, because `AX-HDFCBK-T` is how an Indian inbox addresses a bank but
 * `+919876500000` is all it knows about Sakura. Composing the two is this layer's
 * job and not the data layer's: a message repository that reached into contacts
 * would be two providers in one class (docs/02 §3.2).
 *
 * The two reads are sequential and not concurrent, because the second needs the
 * first: which numbers to look for has to be known before the message store can
 * be asked. One contacts round trip per search is also not the cost worth
 * parallelising -- the view model already spends 250 ms waiting for the typing
 * to stop.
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

        // The name question first, because its answer is part of the message
        // question. Empty for most searches -- nobody is saved as "debited" --
        // and empty as well when `READ_CONTACTS` has been revoked, which leaves
        // the body and address halves answering on their own rather than
        // failing (docs/06 1.6b).
        val numbers = contacts.numbersNamed(trimmed)
        val matches = messages.search(trimmed, numbers)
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
                isDraft = message.box == MessageBox.DRAFT,
            )
        }
    }
}
