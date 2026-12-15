package app.smsorganizer.core.model

/**
 * A message read out of a backup file, before anything is written (steps 2.7b and 2.7d): a text or a picture message.
 */
sealed interface ImportedMessage

/**
 * One part of a multimedia message read from a backup file (step 2.7d, ADR-0028).
 *
 * Not a data class: it holds bytes, whose generated `equals` would compare identities while looking as if it compared
 * contents, and whose generated `toString` would print them (CLAUDE.md: nothing of a message in a log).
 *
 * @property text the words, for a text part; null for anything else.
 * @property data the decoded bytes of an attachment; null for a text part **and** for an attachment the backup left
 * out.
 * @property omitted true when the file says the bytes were not included (`x_omitted`): a restore says so in the message
 *   and writes no file for it.
 */
@Suppress("LongParameterList")
class ImportedPart(
    val sequence: Int,
    val contentType: String,
    val name: String?,
    val contentLocation: String?,
    val contentId: String?,
    val charset: Int,
    val text: String?,
    val data: ByteArray?,
    val omitted: Boolean,
) {
    override fun toString(): String = "ImportedPart(contentType=$contentType, bytes=${data?.size})"
}

/**
 * A multimedia message read from a backup file (step 2.7d, ADR-0028). The mirror of [ExportableMms], with the bytes in.
 *
 * @property date epoch milliseconds, as the file holds it.
 * @property box the provider's `msg_box`: 1 inbox, 2 sent, 3 drafts, 4 outbox. The reader refuses anything else.
 */
@Suppress("LongParameterList")
class ImportedMms(
    val date: Long,
    val dateSent: Long?,
    val box: Int,
    val messageId: String?,
    val contentType: String,
    val messageType: Int,
    val isRead: Boolean,
    val isSeen: Boolean,
    val subscriptionId: Int,
    val subject: String?,
    val addresses: List<MmsAddress>,
    val parts: List<ImportedPart>,
) : ImportedMessage {
    override fun toString(): String = "ImportedMms(parts=${parts.size})"
}
