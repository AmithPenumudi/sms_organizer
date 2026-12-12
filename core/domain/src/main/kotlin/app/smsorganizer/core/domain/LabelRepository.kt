package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.SenderBlockKey

/**
 * The app's own record of what each message is (`04-data-storage.md` §3), as
 * opposed to [MessageRepository], which is the messages themselves.
 *
 * A port of its own, not more methods on [MessageRepository]: that interface's
 * KDoc already said so ("a *different* store"). The provider and the encrypted
 * database fail differently and are kept in step by different rules
 * (docs/04 §3, "Keeping the two stores in sync").
 *
 * Only what has a caller today. The rest of docs/03 §3.1's sketch -- observing
 * labels, setting an override, the scan's "stale rows" query -- arrives with
 * the step that calls it (2.2), because a method declared before its caller is
 * a method nobody tests.
 */
interface LabelRepository {
    /**
     * Writes the label, replacing any earlier one for the same message.
     * Replacing is the contract, not an accident: a message is classified again
     * when the rules change, and the second verdict supersedes the first.
     */
    suspend fun save(label: MessageLabel)

    /** The category the user moved this sender to, or null if they never did. */
    suspend fun senderOverride(sender: SenderBlockKey): Category?
}
