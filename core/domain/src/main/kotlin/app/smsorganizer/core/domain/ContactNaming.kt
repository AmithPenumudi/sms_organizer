package app.smsorganizer.core.domain

/**
 * The one rule for what a conversation is called: contact names where the
 * recipients are saved, the addresses they arrived from otherwise.
 *
 * Shared by `ObserveInbox` and `ObserveConversation` so a thread cannot be
 * called one thing in the list and another inside it. An unsaved sender shows
 * its address, which for an Indian inbox is usually a DLT header like
 * `AX-HDFCBK-T` -- more use than a number would be.
 */
internal suspend fun ContactRepository.nameFor(addresses: List<String>): String =
    // map, then join: joinToString's transform is not inline, so a lookup
    // cannot be suspended inside it.
    addresses.map { address -> lookup(address)?.name ?: address }.joinToString()
