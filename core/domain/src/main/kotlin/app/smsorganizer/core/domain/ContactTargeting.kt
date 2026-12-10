package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.ContactTarget

/**
 * What the contacts app can be asked about the sender of [addresses], or null
 * when the answer is "nothing" (FR-M17, step 1.7c).
 *
 * One rule, shared by `ObserveInbox` and `ObserveConversation` for the reason
 * [nameFor] is shared: the inbox row and the open thread are two surfaces onto
 * the same sender, and an offer that appeared on one and not the other would be
 * a bug nobody could explain. It is `internal` and tested directly, because a
 * guard repeated above is a guard nothing below is checking -- step 1.6a's
 * lesson, and the reason this is not three lines inside each use case.
 *
 * Three questions, in this order, and the order is the cheap one first:
 *
 * 1. **Is there one person to be about?** A group thread has no single sender to
 *    save, which is the same answer `ObserveInbox` already gives a group row's
 *    photo. `distinct` first, because an open thread hands over one address per
 *    message and forty messages from one person is still one person.
 * 2. **Is that address a phone number?** `SenderParser` and nothing else
 *    (`05-classification.md` §4). This is TC-CONT-02: `AX-HDFCBK-T` is a DLT
 *    header, and so is `VM-HDFC1-S`, whose digits are part of a registered
 *    brand and not a subscriber. A rule written here as "does it contain a
 *    digit" would offer to save the second one, and a short code (`56767`) is
 *    not a number either -- `SenderKind` already separates all four, and a
 *    second notion of what a sender is would disagree with the classifier about
 *    exactly the senders an Indian inbox is full of.
 * 3. **Is anybody saved under it?** The contacts provider's answer, through the
 *    cache `PhoneLookupContactRepository` keeps, which is what makes this cheap
 *    enough to ask for every row the inbox draws and what makes a contact saved
 *    while the user was in the contacts app show up without a restart
 *    (TC-CONT-01).
 *
 * A contact with no `lookupUri` is **no target at all** rather than an offer to
 * add. There is a contact, so adding would make a second one under the same
 * number, and there is nothing to open it with: the honest answer is to offer
 * nothing, and the name and photo the row is already showing are unaffected.
 */
internal suspend fun ContactRepository.contactTargetFor(addresses: List<String>): ContactTarget? {
    // The two cheap questions first, together, because they have one answer
    // between them: there is nobody here to be about. Asking the contacts
    // provider before either would be an IPC round trip per DLT sender on every
    // scan, which is what `lookup`'s own digit pre-filter exists to avoid.
    val address = addresses.distinct().singleOrNull()?.takeIf { SenderParser.parse(it).isPhoneNumber } ?: return null

    val contact = lookup(address)
    return if (contact == null) {
        ContactTarget.Unsaved(address)
    } else {
        // Saved, so never an offer to add: a second row under one number is
        // what that would make. With no uri there is nothing to open either,
        // and null is the honest answer.
        contact.lookupUri?.let(ContactTarget::Saved)
    }
}
