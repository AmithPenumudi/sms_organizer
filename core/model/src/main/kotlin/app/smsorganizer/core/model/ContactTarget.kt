package app.smsorganizer.core.model

/**
 * What the contacts app can be asked about the person a conversation is with
 * (FR-M17): save their number, or show the contact they already have.
 *
 * **Two states and not a flag**, because each one carries something different
 * and only one of the two is ever meaningful. An unsaved sender has a number to
 * pre-fill and no contact to open; a saved one has a contact to open and must
 * never be offered a second row under the same number. A `Boolean` plus two
 * nullable strings would be four combinations, of which two mean nothing.
 *
 * **Null -- no target at all -- is the ordinary answer in an Indian inbox.** A
 * DLT header is not a number and cannot become a contact whatever digits it
 * holds (TC-CONT-02), a group thread has no one person to be about, and a
 * contact the provider will not give a lookup key for is one this app can
 * neither open nor safely add to.
 *
 * Decided in `core:domain`, by `contactTargetFor`, and never in a screen: what
 * counts as a phone number is `SenderParser`'s question (`05-classification.md`
 * §4) and whether a contact exists is `ContactRepository`'s.
 */
sealed interface ContactTarget {
    /**
     * Nobody is saved under [number], so the action is *add* -- the contacts
     * app's new-contact screen, pre-filled with it (TC-CONT-01).
     *
     * [number] is the address exactly as the message arrived, which is what the
     * user would have to type otherwise. It is not normalised: `+919876500000`
     * and `09876500000` are the same subscriber to this app (ADR-0010) but not
     * to the person reading the contacts app's form, and rewriting what arrived
     * would put a number on that form that no message in the thread shows.
     */
    data class Unsaved(
        val number: String,
    ) : ContactTarget

    /**
     * There is already a contact, so the action is *open* it.
     *
     * [lookupUri] is `ContactsContract.Contacts.CONTENT_LOOKUP_URI` as a string,
     * built by the data layer from the same `PhoneLookup` row the name came out
     * of. A string rather than a `Uri` because this module has no Android types
     * in it (docs/03 §1) -- the same decision `Contact.photoUri` made.
     *
     * The *lookup* form and not a row id: Android documents the row id as
     * changing "as a result of a sync or aggregation", and the lookup uri as the
     * one to use for "long-term links to contacts".
     */
    data class Saved(
        val lookupUri: String,
    ) : ContactTarget
}
