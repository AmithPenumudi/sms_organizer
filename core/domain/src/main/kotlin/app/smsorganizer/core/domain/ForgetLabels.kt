package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageRef
import kotlin.coroutines.cancellation.CancellationException

/**
 * The app's own deletes taking their labels with them, **at the moment the
 * provider delete has run** (ADR-0019, `docs/04` §3). Called by
 * [DeleteConversation] and [DeleteMessages] after the provider answered, and by
 * step 2.3's auto-clean for the same reason: reconcile is the net for deletes
 * made *elsewhere*, and its mass-delete refusal would refuse to clean up after
 * this app's own feature if it had to be the only path.
 *
 * **A failure here never fails the delete.** The provider is the truth and the
 * messages are gone; a label left behind is reported and caught by reconcile.
 */
class ForgetLabels(
    private val maintenance: LabelMaintenance,
    private val refresh: RefreshConversationCategories,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    /** Labels of these messages, which are gone, then the cache of the threads they were in. */
    suspend fun ofMessages(refs: List<MessageRef>) =
        guarded("forgetMessages") { refresh(maintenance.deleteLabels(refs)) }

    /**
     * After a delete of [refs] that removed fewer rows than asked: the labels of only those [provider] no longer
     * holds. **A delete that returns has not necessarily deleted**: the provider can answer "0 rows" without
     * throwing (docs/04 §3), so what is still there keeps its label. A provider that cannot say keeps them all.
     */
    suspend fun ofShortDelete(
        refs: List<MessageRef>,
        provider: MessageRepository,
    ) = guarded("forgetMessages") {
        val remaining =
            refs.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                provider.existingIds(kind, ofKind.map { it.id }).map { MessageRef(it, kind) }
            }
        refresh(maintenance.deleteLabels(refs - remaining.toSet()))
    }

    /** Labels of a whole thread, then its cache (the provider has no newest message for it now). */
    suspend fun ofThread(threadId: Long) =
        guarded("forgetThread") {
            maintenance.deleteLabelsOfThread(threadId)
            refresh(setOf(threadId))
        }

    private suspend fun guarded(
        stage: String,
        work: suspend () -> Unit,
    ) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            reportFailure(stage, failure)
        }
    }
}
