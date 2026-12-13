package app.smsorganizer.core.domain

import kotlin.coroutines.cancellation.CancellationException

/**
 * Brings the conversation category cache back in line with the provider after a
 * delete (ADR-0017: the cache "does not heal itself"; ADR-0019).
 *
 * For each thread: the provider's newest message, its label's category and the
 * message's own date. No newest message, or a newest message with no label, is
 * null and null, which reads as Personal until the next label write fills it in.
 *
 * **A thread the provider cannot answer for is left alone**, and reported: a
 * stale category for one thread is the cost of a provider that was not asked
 * properly, and a wrong one written in its place would be worse.
 *
 * @param reportFailure stage and exception only, never an id or an address.
 */
class RefreshConversationCategories(
    private val messages: MessageRepository,
    private val labels: LabelRepository,
    private val maintenance: LabelMaintenance,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    suspend operator fun invoke(threadIds: Set<Long>) {
        for (threadId in threadIds) {
            try {
                refresh(threadId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") failure: Exception,
            ) {
                reportFailure("refreshCategory", failure)
            }
        }
    }

    private suspend fun refresh(threadId: Long) {
        val latest = messages.latestOf(threadId)
        val classification = latest?.let { labels.classificationOf(it.ref) }
        if (latest == null || classification == null) {
            maintenance.setConversationCache(threadId, null, null)
        } else {
            maintenance.setConversationCache(threadId, classification.category, latest.date)
        }
    }
}
