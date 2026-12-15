package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser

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
    namesFor(addresses).titleFor(addresses)

/**
 * What to call each of [addresses], by the same rule, with one lookup per
 * person however many times they appear.
 *
 * A group conversation needs the names one at a time as well as joined into a
 * title -- a bubble has to say who sent it (FR-M6) -- and asking twice for a
 * thread of forty messages from four people is four lookups wasted.
 */
internal suspend fun ContactRepository.namesFor(addresses: List<String>): Map<String, String> =
    // map, then associate: associateWith's transform is not inline, so a lookup
    // cannot be suspended inside it.
    addresses
        .distinct()
        .map { address ->
            address to (lookup(address)?.name ?: agentNameOrNull(address) ?: address)
        }.toMap()

/** An RBM agent is named from its address (ADR-0029); anything else has no name to give. */
private fun agentNameOrNull(address: String): String? = SenderParser.parse(address).displayName

/**
 * Those names joined into a title, in the order the addresses were given and
 * each person named once -- a thread of forty messages from one person is still
 * called after them once.
 */
internal fun Map<String, String>.titleFor(addresses: List<String>): String =
    addresses.distinct().joinToString { address -> getValue(address) }
