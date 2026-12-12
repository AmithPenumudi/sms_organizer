package app.smsorganizer.core.database

import androidx.room.withTransaction
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationCategorySnapshot
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderMove

/**
 * "Move to..." (FR-S5, `02-architecture.md` §4.4), in **one transaction**: the
 * sender's override, every label of that sender, and the cached category of the
 * threads that sender is alone in (ADR-0017). Returns what each was, for [undoMove].
 *
 * Half a move -- the override written and the labels not -- would be a sender
 * whose old messages say one tab and whose new ones say another, so the three go
 * together or not at all.
 */
suspend fun AppDatabase.moveSender(
    sender: SenderBlockKey,
    to: Category,
    now: Long,
): SenderMove =
    withTransaction {
        val (kind, key) = sender.profileKey
        val labels = messageLabels()
        val profiles = senderProfiles()

        val previousOverride = categoryOrNull(profiles.overrideCategory(kind, key))
        val before = labels.labelsOfSender(kind, key)
        val threads = labels.threadsOnlyFrom(kind, key)
        // Every thread the move will touch, with what it was -- **including a
        // thread that had no row at all** (every label migrated from schema 1 is
        // one): the move creates the row, and undo has to be able to say "there
        // was no category".
        val existing = labels.conversationsOf(threads).associateBy { it.threadId }
        val conversationsBefore =
            threads.map { threadId ->
                val row = existing[threadId]
                ConversationCategorySnapshot(threadId, categoryOrNull(row?.category), row?.categoryAt)
            }

        profiles.setOverride(kind, key, to.name, now)
        labels.relabelSender(kind, key, to.name, now)
        threads.forEach { labels.createConversation(ConversationMetaEntity(threadId = it)) }
        labels.setConversationCategory(threads, to.name)

        SenderMove(
            sender = sender,
            to = to,
            previousOverride = previousOverride,
            labels = before.map { it.toModel() },
            conversations = conversationsBefore,
        )
    }

/**
 * Puts back everything [moveSender] changed, **in the same transaction**: the
 * override (or its absence), the labels, and the cached category of each thread
 * with the date it came from. An undo that restored only the first would leave
 * the threads in the wrong tab until something else happened to write them.
 */
suspend fun AppDatabase.undoMove(
    move: SenderMove,
    now: Long,
) {
    withTransaction {
        val (kind, key) = move.sender.profileKey
        val labels = messageLabels()

        senderProfiles().setOverride(kind, key, move.previousOverride?.name, now)
        labels.restore(move.labels.map { it.toEntity() })
        move.conversations.forEach { snapshot ->
            labels.restoreConversationCategory(snapshot.threadId, snapshot.category?.name, snapshot.categoryAt)
        }
    }
}
