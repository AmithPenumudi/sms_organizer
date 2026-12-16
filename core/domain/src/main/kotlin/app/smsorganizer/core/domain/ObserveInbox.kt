package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.PerfCount
import app.smsorganizer.core.model.PerfStage
import app.smsorganizer.core.model.StageTrace
import app.smsorganizer.core.model.stage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach

/**
 * The inbox: conversations from the provider, with their recipients resolved to
 * contact names (`02-architecture.md` §3.2), minus the ones the user has
 * blocked.
 *
 * Each row carries the tab it belongs in ([ConversationSummary.category], by
 * [categoryIn]). The tab is *chosen* downstream, by the screen's state: this
 * returns every conversation so that the three tabs and their unread counts
 * come from one list and cannot disagree.
 *
 * What a row is called comes from [summarise], shared with [ObserveBlocked] and
 * with `ObserveConversation` so a thread cannot be called one thing in the list
 * and another inside it.
 *
 * **Archived conversations leave this list too** (FR-M15, step 2.5a) and are [ObserveArchived]'s;
 * a pinned one comes first (FR-M16, [pinnedFirst]). A conversation that is both blocked and
 * archived is in neither: blocking hides it, and hiding wins.
 *
 * **Blocked senders leave this list** (FR-M12, step 1.6d). Both halves of that
 * requirement are one predicate, [blockedBy]: a conversation the Blocked folder
 * shows is a conversation this one does not, so neither list can drift into
 * showing a thread the other one also shows.
 *
 * It takes the five sources, the dispatcher, and (step 2.8k) the debug-only trace with its clock: each is a different
 * thing it builds on, which is why the parameter list is long.
 */
@Suppress("LongParameterList")
class ObserveInbox(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val blockedSenders: BlockedSenderRepository,
    private val labels: LabelRepository,
    private val meta: ConversationMetaRepository,
    /** Where the lists are built: **never the collector's thread**, which is Main for a screen (docs/10 §6 rule 6). */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Debug-only stage timings of the first emission (step 2.8k); [StageTrace.Off] in a build that ships. */
    private val trace: StageTrace = StageTrace.Off,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    operator fun invoke(): Flow<List<ConversationSummary>> =
        flow {
            // Per collection, so a second collector is timed from its own start.
            val startedAt = nanoTime()
            val inboxSeen = Once()

            fun <T> Flow<T>.firstValueTimed(stage: PerfStage): Flow<T> {
                val seen = Once()
                return onEach { if (seen.first()) trace.stage(stage, (nanoTime() - startedAt) / NANOS_PER_MS) }
            }
            emitAll(
                combine(
                    messages.observeConversations().firstValueTimed(PerfStage.FirstProvider),
                    blockedSenders.observeBlocked().firstValueTimed(PerfStage.FirstBlocked),
                    labels.observeConversationCategories().firstValueTimed(PerfStage.FirstCategories),
                    labels.observeSenderOverrides().firstValueTimed(PerfStage.FirstOverrides),
                    meta.observeOrganised().firstValueTimed(PerfStage.FirstOrganised),
                ) { conversations, blocked, cached, overrides, organised ->
                    conversations
                        .filter { it.blockedBy(blocked).isEmpty() && organised[it.threadId]?.archived != true }
                        .map {
                            it.summarise(contacts).copy(
                                category = it.categoryIn(cached, overrides),
                                sender = it.soleSender(),
                                isPinned = organised[it.threadId]?.pinned == true,
                                isMuted = organised[it.threadId]?.muted == true,
                            )
                        }.pinnedFirst(organised)
                }.onEach { rows ->
                    if (inboxSeen.first()) {
                        trace.stage(
                            PerfStage.FirstInbox,
                            (nanoTime() - startedAt) / NANOS_PER_MS,
                            mapOf(PerfCount.Rows to rows.size),
                        )
                    }
                },
            )
        }.flowOn(dispatcher)

    /** True the first time it is asked, false after. One per source per collection. */
    private class Once {
        private var done = false

        fun first(): Boolean = !done.also { done = true }
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}
