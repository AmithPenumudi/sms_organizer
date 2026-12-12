package app.smsorganizer.core.domain

/**
 * *Mark everything read* (FR-M18, TC-SEL-03, step 1.7d).
 *
 * **Half of TC-SEL-03, and the other half cannot exist yet.** The test names
 * muted and archived threads; muting is FR-M19 and archiving is FR-M15, both of
 * which arrive in phase 2.5, so in phase 1 there is no muted thread and no
 * archived thread for the claim to be about. `docs/07` §7.2 row 1.7d-a carries the
 * remainder. What this must **not** do is add a `muted` or `archived` column to
 * make the test assertable: that is 2.5's decision, and a flag written by the
 * step that marks threads read is a flag nothing reads (`docs/06` §1.7).
 *
 * The cancel is in a `finally` for [MarkConversationRead]'s reason: the user
 * asked for one thing, and leaving every notification up would show them that
 * it visibly did not happen. The failure is still thrown.
 */
class MarkAllRead(
    private val messages: MessageRepository,
    private val notifier: Notifier,
) {
    suspend operator fun invoke() {
        try {
            messages.markAllRead()
        } finally {
            notifier.cancelAllIncoming()
        }
    }
}
