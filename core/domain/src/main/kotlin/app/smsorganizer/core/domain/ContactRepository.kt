package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact

/**
 * Phone number to saved contact.
 *
 * Two callers want this: FR-M14, which shows names and photos instead of
 * numbers, and the `CONTACT` branch of the classifier (`05-classification.md`
 * §2), which calls anything from a saved contact PERSONAL.
 *
 * One method, because the cache `02-architecture.md` §3.2 asks for and the way
 * it is invalidated are the implementation's business, not the caller's. A
 * change signal for the UI arrives with the screen that needs one (1.2b): the
 * inbox has to re-render when a number becomes a contact, but there is no
 * screen to re-render yet.
 */
interface ContactRepository {
    /** The contact saved under [address], or null if there is none. */
    suspend fun lookup(address: String): Contact?
}
