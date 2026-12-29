package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a block did (step 2.19, ADR-0047). A sealed type so that **another refusal can join it without reshaping the
 * callers** (step 2.29 adds a warning that blocking also deletes history): a caller proceeds on [Blocked] and, for
 * anything else, stays where it is and tells the user why.
 */
sealed interface BlockResult {
    /** The sender is blocked. */
    data object Blocked : BlockResult

    /**
     * Refused: a message is scheduled to this person and has not gone. Nothing was blocked. The user can delete it or
     * let
     * it send, and then block (owner decision, 2026-12-28).
     */
    data object RefusedPending : BlockResult
}

/**
 * Blocks whoever sent a message (FR-M12, step 1.6d), **unless a message is scheduled to them** (FR-M21, step 2.19).
 *
 * It takes the address as it arrived and asks `SenderParser` who that is, which
 * is the one rule in this use case and the reason it exists: a screen may not
 * reach the parser -- `core:classifier` is not something a feature module can
 * see (`03-code-structure.md` §1) -- and a screen that worked out the key itself
 * would be a second opinion on who a sender is.
 *
 * So blocking `AX-HDFCBK-T` from a thread blocks the brand, and the next message
 * from `VM-HDFCBK-T` is blocked too (TC-BLK-02).
 *
 * **The refusal is the rule's one route that closes by saying no to the user**, so it is worded narrowly: only a
 * `PENDING`
 * message prevents a block (`hasPendingTo`), never a failed or interrupted one, because a user must always be able to
 * block a spammer. **A store that cannot be read does not stop the block** (it fails open, reported): refusing to block
 * because the outbox will not open would be the opposite of the rule's purpose.
 */
class BlockSender(
    private val blockedSenders: BlockedSenderRepository,
    private val scheduled: ScheduledMessageRepository,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /**
     * Whether [invoke] would refuse, without blocking. A screen that wants to ask the user something **before** a
     * block asks this first: a block that cannot happen must not first ask for a confirmation (2.29 meeting 2.19).
     */
    suspend fun wouldRefuse(address: String): Boolean = hasPending(SenderParser.blockKey(address))

    suspend operator fun invoke(address: String): BlockResult {
        val sender = SenderParser.blockKey(address)
        if (hasPending(sender)) return BlockResult.RefusedPending

        blockedSenders.block(sender)
        return BlockResult.Blocked
    }

    private suspend fun hasPending(sender: app.smsorganizer.core.model.SenderBlockKey): Boolean =
        try {
            scheduled.hasPendingTo(sender)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure("blockPendingCheck", failure)
            false
        }
}
