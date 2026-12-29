package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.SenderBlockKey
import java.util.concurrent.ConcurrentHashMap

/**
 * The senders whose conversation delete is **waiting out its undo window** (ADR-0009), shared between the inbox, which
 * holds and releases them, and the fire path of a scheduled message, which must not send to one of them.
 *
 * Why it exists (step 2.18): a delete is deferred ten seconds so it can be undone, and a scheduled message to that
 * recipient can come due inside those ten seconds. Cancelling it at the tap would silently destroy a message the user
 * wanted if they then undo; doing nothing would let the race send a message the delete is about to remove. So the fire
 * path **holds** it: not claimed, not sent, armed again for just after the window. If the delete commits, the message
 * is forgotten with the conversation before that alarm fires; if it is undone, the alarm sends it, a few seconds late.
 *
 * In memory on purpose. A process that dies in the window never ran the delete, so nothing was removed and nothing
 * needs holding.
 */
class DeleteWindow {
    private val held = ConcurrentHashMap<SenderBlockKey, Int>()

    /** Counted, so two overlapping holds of one sender do not release each other. */
    fun hold(senders: Collection<SenderBlockKey>) {
        senders.forEach { held.merge(it, 1, Int::plus) }
    }

    fun release(senders: Collection<SenderBlockKey>) {
        senders.forEach { held.computeIfPresent(it) { _, count -> if (count > 1) count - 1 else null } }
    }

    /** Whether [address] is, by the app's own notion of "the same sender", one whose delete is waiting. */
    fun isHeld(address: String): Boolean = held.containsKey(SenderParser.blockKey(address))

    companion object {
        /** A held message is armed again this long after it was held: just past the ten-second window. */
        const val RECHECK_MS = 11_000L
    }
}
