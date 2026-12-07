package app.smsorganizer.core.model

/**
 * Which message, exactly: the id **and** the table it is in.
 *
 * `content://sms` and `content://mms` both count `_id` from 1
 * (`04-data-storage.md` §2, §3), so a thread can hold an SMS 42 and an MMS 42
 * that are different messages. Anywhere a message has to be named across a
 * boundary -- a navigation argument, a scroll target, and the `(kind,
 * provider_id)` primary key `04-data-storage.md` §3 gives the label table in
 * 2.1 -- the id alone is ambiguous, and a pair of parameters that are only
 * meaningful together is the shape this type exists to replace.
 */
data class MessageRef(
    val id: Long,
    val kind: MessageKind,
)

/** Where this message is, for anything that has to point back at it. */
val Message.ref: MessageRef get() = MessageRef(id = id, kind = kind)
