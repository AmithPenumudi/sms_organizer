package app.smsorganizer.core.model

/**
 * Which provider table a message came from (`04-data-storage.md` §2, §3).
 *
 * It is part of a message's identity, not a detail of it: `content://sms` and
 * `content://mms` both count `_id` from 1, so a thread can hold an SMS 42 and an
 * MMS 42 that are different messages. Anything keyed on the id alone -- the
 * conversation list's own keys, and the label table in 2.1, whose primary key
 * `04-data-storage.md` §3 already writes as (kind, provider_id) -- would treat
 * the two as one.
 */
enum class MessageKind {
    SMS,
    MMS,
}
