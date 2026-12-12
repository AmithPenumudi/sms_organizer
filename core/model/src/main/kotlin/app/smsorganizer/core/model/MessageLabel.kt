package app.smsorganizer.core.model

/**
 * What the app knows *about* one message, as opposed to the message itself
 * (`04-data-storage.md` §3, `message_label`).
 *
 * The message body is never in here: the Telephony provider is the source of
 * truth for messages and this is a side record keyed by the provider's id
 * (§1). [message] is a [MessageRef] and not a bare id for the reason that type
 * exists -- `content://sms` and `content://mms` both count from 1.
 *
 * @param sender who sent it, as [SenderBlockKey] -- the same identity a block and
 *   a category override are stored against, so a short code `56767` and the
 *   brand of `AX-56767-T` stay two senders here too (docs/04 §3).
 * @param classifierVersion the rules that produced [classification], so a later
 *   scan can redo the rows an older version labelled.
 * @param classifiedAt epoch milliseconds.
 */
data class MessageLabel(
    val message: MessageRef,
    val threadId: Long,
    val sender: SenderBlockKey,
    val classification: Classification,
    val classifierVersion: Int,
    val classifiedAt: Long,
)
