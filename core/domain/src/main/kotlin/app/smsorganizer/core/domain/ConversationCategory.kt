package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.SenderBlockKey

/**
 * Which tab a conversation is in (`05-classification.md` §7, FR-S2), by the three
 * rules of that section in the order it gives them:
 *
 * 1. **A group is Personal.** Several recipients is a conversation among people,
 *    whatever a brand-shaped member of it would score alone.
 * 2. **The sender's override** if the user moved the sender.
 * 3. **The cached category of the latest message** (ADR-0017), and **Personal**
 *    for a thread nothing has labelled yet: never a place that is not a tab.
 *
 * Read at display time, not written into the cache: an override is a fact about
 * a sender, so moving one sender moves every thread that sender is alone in
 * without a write to each, and undoing it moves them back.
 */
internal fun Conversation.categoryIn(
    cached: Map<Long, Category>,
    overrides: Map<SenderBlockKey, Category>,
): Category {
    if (recipientIds.size > 1 || addresses.size > 1) return Category.PERSONAL
    val sender = addresses.singleOrNull()?.let(SenderParser::blockKey)
    return sender?.let(overrides::get) ?: cached[threadId] ?: Category.PERSONAL
}
