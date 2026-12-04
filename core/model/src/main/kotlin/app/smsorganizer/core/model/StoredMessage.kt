package app.smsorganizer.core.model

/**
 * A message that is now in the Telephony provider, and whether putting it there
 * was new work (`03-code-structure.md` §3.1).
 *
 * [isNew] exists because Android redelivers `SMS_DELIVER` if the receiver dies
 * before finishing, so the same message can arrive twice. The provider write is
 * idempotent -- the second attempt finds the first row and reuses it
 * (`02-architecture.md` §4.1) -- but the *notification* is not idempotent by
 * itself: posting the same notification again alerts the user again, so one
 * message would buzz twice. The caller needs to be able to tell the difference,
 * and only the write knows.
 */
data class StoredMessage(
    val message: Message,
    val isNew: Boolean,
)
