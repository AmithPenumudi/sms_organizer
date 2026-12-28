package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.model.ref

/**
 * What happens to a received message once it is safely stored: look the sender
 * up, classify it, tell the user, mark the row seen -- in that order
 * (`02-architecture.md` §4.1).
 *
 * Shared by [ProcessIncomingSms] and [ProcessIncomingMms], because the order is
 * the part of the receive path with consequences and an order written out twice
 * is an order that drifts. What differs between an SMS and an MMS is where the
 * words come from and which table they were written to, and that is the caller's
 * half.
 *
 * **A blocked sender's group message is announced** (step 2.20, ADR-0048). A
 * block says "not this person, to me"; a group is a conversation other people
 * are in, and silencing it would silence them. This is also the only place the
 * question can be asked: whether a message is a group one is known from its
 * recipients, and those arrive with the *download* -- the push that announced it
 * carries none -- so the push path fetches a blocked sender's message and this
 * path judges it. What that costs is the sender's data, spent before the verdict
 * (docs/02 §4.1).
 *
 * **This is also where a block is honoured** (FR-M12, step 1.6d), for the
 * reason the order is here: it is the one place both arrival paths pass through
 * once the message is safely stored, so the rule is testable in one place rather
 * than two -- and an MMS, whose sender is in a table of its own rather than in a
 * column of the row (`04-data-storage.md` §2), is covered by the same line of
 * code as an SMS. Below here is `core:notifications`, which is given a message
 * and a channel; a sender it should say nothing about is not a notification
 * built differently, it is a notification not built.
 *
 * Internal: it is a step inside the two use cases, not a third one for anything
 * else to call.
 *
 * **The verdict is remembered** (step 2.1): the label is saved *before* the
 * notification, as the sequence in docs/02 §4.1 draws it, and a sender the user
 * moved to another tab is classified as that tab ([SmsInput.senderOverride]).
 * Both touch the encrypted database, and the database is exactly the thing that
 * can be unavailable (a lost key, `04-data-storage.md` §4), so neither is
 * allowed to cost the notification: a lookup that fails means "no override" and
 * a save that fails means "no label", each reported, and the user is still told
 * about their message. `ScanInbox` (2.2) labels what this missed.
 *
 * **A muted thread is stored, classified, marked seen and un-archived, and not announced** (FR-M19,
 * step 2.5b, ADR-0023). The mute is asked at the moment the message arrives, and **fails open**
 * for the reason the block list does.
 *
 * **A channel the user switched off is stored, classified, marked seen and un-archived, and not
 * announced** (FR-S12, step 2.10, ADR-0041) -- the same shape as a muted thread, and in the same
 * `if`, deliberately not a fourth early `return`: the label, the un-archive and the seen mark are
 * about the message *existing*, and only the notification is about announcing it.
 *
 * **There are now three suppressions -- a blocked sender, a muted thread, a switched-off channel --
 * and their order does not matter.** All three only ever suppress; not one of them is a
 * notify-despite. So the order they are asked in changes how much work is done and never the
 * outcome, and no precedence bug is reachable here. The order that *is* written is cheapest-first
 * and most-specific-first: a block is a statement about a person, a mute about one conversation, a
 * switch about a whole category, and the block also skips classification entirely. A later reader
 * should not re-derive this nervously, or "fix" an order that was never wrong.
 *
 * **The block list fails open, and that is a decision, not a consequence**
 * (ADR-0015): it is in the same database, but unlike a label it is a *user
 * preference*, so the two goals conflict -- "never announce a blocked sender"
 * (FR-M12) against "the user learns of their messages". A block that cannot be
 * read means "not blocked".
 *
 * **No label when classification failed** (TC-UC-02): a confidence-0 fallback
 * is not a verdict, and saving it would make the scan treat the row as done.
 * **No label for a blocked sender** either, for the reason the block branch
 * already gives.
 *
 * @param classify the classifier's `classify`, passed as a function rather than
 *   as the `Classifier` class, which keeps `core:classifier` out of this
 *   module's API.
 * @param labels where the verdict is kept, and where a user's override is read.
 * @param now epoch milliseconds, for `classifiedAt`. A function so a test can
 *   hand it a fixed one (docs/10 §3.5).
 * @param reportFailure where a swallowed failure goes. No default: the one thing
 *   worse than a misclassified message is a misclassification nobody can see
 *   afterwards.
 * @param channelEnabled whether the channel this verdict would post on is one
 *   the user still wants announced (FR-S12). A function taking the
 *   `Classification`, because the classification-to-channel mapping belongs to
 *   `core:notifications` and this module may not see it. **Defaults to
 *   announcing**, which keeps every caller written before step 2.10 compiling
 *   and saying what it said -- but a test of the switch that leaned on that
 *   default would be testing nothing, so 2.10's own tests all pass one.
 *
 * `LongParameterList` is suppressed: the parameters are the pipeline's ports (the
 * provider, contacts, the classifier, the label store, the notifier, the block
 * list) plus the clock and the failure sink, and each is a different thing the
 * pipeline needs. Bundling them into a holder would only move the list, and
 * would hide from the composition root which of them a use case really uses.
 */
@Suppress("LongParameterList")
internal class ClassifyAndNotify(
    private val messages: MessageRepository,
    private val contacts: ContactRepository,
    private val classify: (SmsInput) -> Classification,
    private val labels: LabelRepository,
    private val now: () -> Long,
    private val notifier: Notifier,
    private val blockedSenders: BlockedSenderRepository,
    private val reportFailure: (String, Throwable) -> Unit,
    private val organised: ConversationMetaRepository,
    private val offerCopyOtp: suspend () -> Boolean = { true },
    private val channelEnabled: suspend (Classification) -> Boolean = { true },
) {
    /**
     * @param stored the row as the provider now holds it -- what the
     *   notification is built from and what gets marked seen.
     * @param address the sender, for the lookup and for the classifier.
     * @param body the words to classify, which for an MMS are its text parts.
     * @param isGroup whether the message is addressed to a group (step 2.20,
     *   ADR-0048). A block is a statement about a person in a conversation with
     *   the user, and it does not reach into a group other people are also in,
     *   so a blocked sender's group message is announced like anyone else's.
     *   `IncomingMms.isGroup` is the one definition; an SMS is never a group
     *   message, which is why [ProcessIncomingSms] passes false rather than
     *   this defaulting to it -- a default would make the SMS path's answer
     *   look like an omission.
     */
    suspend operator fun invoke(
        stored: Message,
        address: String,
        body: String,
        isGroup: Boolean,
    ) {
        val sender = SenderParser.blockKey(address)
        if (!isGroup && blockedSenders.isBlockedFailingOpen(sender, reportFailure)) {
            // FR-M12: stored, never announced. The row is already in the
            // provider -- blocking a sender hides their messages, it does not
            // throw them away, and the Blocked folder is that same row read
            // through `ObserveBlocked`.
            //
            // Nothing is looked up and nothing is classified either: both exist
            // to decide what the notification says, and there is no
            // notification. The label is `ScanInbox`'s to write, as it is for
            // every message this path does not classify.
            markSeen(stored)
            return
        }

        val contact = contacts.lookup(address)
        val override =
            runCatching { labels.senderOverride(sender) }
                .onFailure { failure -> reportFailure("senderOverride", failure) }
                .getOrNull()
        val verdict =
            runCatching {
                classify(
                    SmsInput(
                        address = address,
                        body = body,
                        isContact = contact != null,
                        senderOverride = override,
                    ),
                )
            }.onFailure { failure -> reportFailure("classify", failure) }
        val classification = verdict.getOrDefault(UNCLASSIFIED)

        verdict.onSuccess { saveLabel(stored, sender, it) }

        if (!isMuted(stored.threadId) && channelAllows(classification)) {
            notifier.notifyIncoming(
                message = stored,
                // The same rule `nameFor` applies -- name if saved, address if not
                // -- using the lookup already done above rather than calling it and
                // paying for a second IPC round trip per received message. Its
                // group-joining half has nothing to do here: a notification is from
                // one sender.
                displayName = contact?.name ?: address,
                classification = classification,
                offerCopyOtp = offerCopyOtp(),
            )
        }

        unarchive(stored.threadId)
        markSeen(stored)
    }

    private suspend fun saveLabel(
        stored: Message,
        sender: SenderBlockKey,
        classification: Classification,
    ) {
        runCatching {
            labels.save(
                MessageLabel(
                    message = stored.ref,
                    threadId = stored.threadId,
                    sender = sender,
                    classification = classification,
                    classifierVersion = CLASSIFIER_VERSION,
                    classifiedAt = now(),
                ),
                messageDate = stored.timestamp,
            )
        }.onFailure { failure -> reportFailure("saveLabel", failure) }
    }

    /**
     * Whether the thread is muted, **failing open** (FR-M19, ADR-0023, the direction ADR-0015 chose
     * for blocks): a store that cannot be read means "not muted" and a notification the user did not
     * want, never a message they were not told about. The failure is reported.
     */
    private suspend fun isMuted(threadId: Long): Boolean =
        runCatching { organised.isMuted(threadId) }
            .onFailure { failure -> reportFailure("isMuted", failure) }
            .getOrDefault(false)

    /**
     * Whether the user still wants this message's channel announced (FR-S12, step 2.10),
     * **failing open** like the two suppressions above it: a preference that cannot be read
     * means "announce it".
     *
     * **It is asked about the [Classification], not about a channel**, because the channel is
     * `core:notifications`' word and this module may not see it (docs/03 §1). The composition
     * root hands over a function that maps the verdict to a channel with
     * `MessageChannel.forIncoming` -- the one place that mapping is written -- and looks the
     * switch up. The same reason [classify] is a function here rather than the `Classifier`.
     *
     * **The channel is the one the notification would really post to**, with no special case
     * for a verdict that failed: a failed classification already falls back to
     * [Category.PERSONAL] and would post on Personal, so Personal's switch is the one that
     * governs it. Exempting it would mean a notification arriving on a channel the user had
     * switched off, which is the switch lying in the other direction.
     */
    private suspend fun channelAllows(classification: Classification): Boolean =
        runCatching { channelEnabled(classification) }
            .onFailure { failure -> reportFailure("channelEnabled", failure) }
            .getOrDefault(true)

    /**
     * A message in an archived thread brings it back to the inbox (FR-M15, TC-ARCH-02,
     * ADR-0022): an archive that swallowed a message silently would be indistinguishable from
     * losing it (NFR-3).
     *
     * **After the notification, and failing open**: the user is told first, and a store that
     * cannot be written costs the un-archive and nothing else -- reported, never thrown. The
     * thread then stays in the Archived folder with a notification standing for it; why that is
     * accepted, and why "archived" is not derived at read time instead, is ADR-0022's.
     */
    private suspend fun unarchive(threadId: Long) {
        runCatching { organised.unarchiveOnArrival(threadId) }
            .onFailure { failure -> reportFailure("unarchiveOnArrival", failure) }
    }

    /**
     * After notifying, not before: `seen` says the user has been told about this
     * message, and docs/10 §4 wants it set so that some Android versions do not
     * add a "new message" notification of their own beside ours. A failure here
     * costs that flag and nothing else -- the message is stored and the
     * notification is up -- so it is reported rather than thrown.
     *
     * A blocked sender's message is marked seen too, and that is the same
     * reason read the other way round: the one notification FR-M12 has to
     * prevent is this app's, but a platform that notices an unseen row and
     * announces it itself would undo the block on some phones.
     */
    private suspend fun markSeen(stored: Message) {
        runCatching { messages.markSeen(stored) }
            .onFailure { failure -> reportFailure("markSeen", failure) }
    }

    private companion object {
        /**
         * What a message gets when classification failed.
         *
         * PERSONAL, not a "could not classify" category: the categories are the
         * three tabs a user looks in, and a message hidden in a fourth place
         * nobody opens is a message lost. [Reason.DEFAULT] already means "nothing
         * matched; fall back to PERSONAL rather than hide a message", which is
         * exactly what happened. Confidence 0 says the verdict carries no
         * information, so `ScanInbox` will redo it.
         */
        val UNCLASSIFIED = Classification(Category.PERSONAL, Reason.DEFAULT, confidence = 0f)
    }
}
