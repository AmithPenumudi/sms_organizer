package app.smsorganizer.core.domain

/**
 * What the Mark read action on a notification does (docs/02 §3.4, FR-M10).
 *
 * Two things have to happen and they live in different places: the provider
 * holds `read`/`seen`, and the notification shade holds the notification. Doing
 * only the first leaves the user looking at a notification for a message the app
 * now treats as read; doing only the second means the next inbox read brings the
 * unread state straight back.
 *
 * The cancel is in a `finally`, so a provider write that fails still takes the
 * notification down. The user asked for one thing; leaving the notification up
 * would show them that it visibly did not happen, with no way to ask again. The
 * failure is still thrown, because the caller is a receiver that has to log it.
 */
class MarkConversationRead(
    private val messages: MessageRepository,
    private val notifier: Notifier,
) {
    suspend operator fun invoke(threadId: Long) {
        try {
            messages.markThreadRead(threadId)
        } finally {
            notifier.cancel(threadId)
        }
    }
}
