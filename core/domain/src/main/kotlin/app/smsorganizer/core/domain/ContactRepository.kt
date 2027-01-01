package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact

/**
 * The contacts provider, in the two directions this app asks it about.
 *
 * [lookup] is number to contact, which is FR-M14 (names and photos instead of
 * numbers) and the `CONTACT` branch of the classifier
 * (`05-classification.md` §2). [numbersNamed] is the opposite direction and
 * arrived with step 1.6b: a search for "Sakura" has to become a question about
 * `+919876500000`, which is the only thing the message store knows her by.
 *
 * Two methods and not one per caller, because the cache `02-architecture.md`
 * §3.2 asks for and the way it is invalidated are the implementation's business,
 * not the caller's. A change signal for the UI arrives with the screen that
 * needs one (1.2b).
 *
 * Neither [lookup] nor [numbersNamed] reports a refused read as an error
 * ([isSaved] does, on purpose). `READ_CONTACTS` is granted
 * after the role (docs/02 §5) and can be revoked at any time; a name this app
 * cannot read is not a failure the user has to be told about, because every
 * screen already has something to show instead -- the address the message
 * arrived from.
 */
interface ContactRepository {
    /** The contact saved under [address], or null if there is none. */
    suspend fun lookup(address: String): Contact?

    /**
     * Whether contacts access is granted right now. A precondition only: it can be revoked after this answers,
     * which is why [isSaved] also refuses to guess.
     */
    fun canReadContacts(): Boolean

    /**
     * Whether [address] belongs to a saved contact, **or throws when the contacts cannot say**. [lookup] answers
     * null both for "not saved" and for "refused", which is right for drawing a name and wrong for a rule that
     * deletes what is not from a contact (FR-S8).
     */
    suspend fun isSaved(address: String): Boolean

    /**
     * The phone numbers of the saved contacts whose name matches [name]
     * (FR-M11, step 1.6b, TC-SRCH-04).
     *
     * Numbers as the contacts provider holds them -- `+91 98765 00000`,
     * `098765 00000`, whatever the user typed when they saved it. Turning one of
     * those into something that matches the message store's `address` column is
     * the data layer's problem and not the caller's (ADR-0010), because how an
     * address is matched is a fact about that table.
     *
     * What counts as a match is the contacts provider's own rule, and it is
     * deliberately not specified here: the platform documents the filter as
     * applying to display names and says nothing about whether that is a
     * prefix, a substring or a token. What this app asks for is pinned by a
     * test on the implementation rather than described here, because an
     * undocumented matcher is not something an interface can promise.
     *
     * **Capped by the implementation**, not by the caller, for the reason
     * [MessageRepository.search] is: how many numbers are worth putting in one
     * selection is a fact about the query, and one answer is better than one per
     * screen. The cap is reached by a name so short it matches most of an address
     * book, where the honest answer is that the query is not yet a name.
     *
     * An empty list is the ordinary answer -- most searches are not a person's
     * name -- and is also what a revoked `READ_CONTACTS` gives, which leaves a
     * search matching bodies and addresses and nothing else.
     */
    suspend fun numbersNamed(name: String): List<String>

    /**
     * The phone number on the row the system contact picker returned (FR-M7, step 2.44), or null when it cannot be
     * read. [uri] carries its own temporary read grant, so this **works without `READ_CONTACTS`**.
     */
    suspend fun numberAt(uri: String): String?
}
