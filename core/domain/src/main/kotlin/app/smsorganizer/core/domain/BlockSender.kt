package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser

/**
 * Blocks whoever sent a message (FR-M12, step 1.6d).
 *
 * It takes the address as it arrived and asks `SenderParser` who that is, which
 * is the one rule in this use case and the reason it exists: a screen may not
 * reach the parser -- `core:classifier` is not something a feature module can
 * see (`03-code-structure.md` §1) -- and a screen that worked out the key itself
 * would be a second opinion on who a sender is.
 *
 * So blocking `AX-HDFCBK-T` from a thread blocks the brand, and the next message
 * from `VM-HDFCBK-T` is blocked too (TC-BLK-02).
 */
class BlockSender(
    private val blockedSenders: BlockedSenderRepository,
) {
    suspend operator fun invoke(address: String) {
        blockedSenders.block(SenderParser.blockKey(address))
    }
}
