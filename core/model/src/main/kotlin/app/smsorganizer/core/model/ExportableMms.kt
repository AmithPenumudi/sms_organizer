package app.smsorganizer.core.model

/** One address of a multimedia message, as the provider holds it: [type] is 137 from, 151 to, 130 cc, 129 bcc. */
data class MmsAddress(
    val address: String,
    val type: Int,
    val charset: Int = 0,
)

/**
 * One part of a message to be backed up, **without its bytes** (step 2.7d, ADR-0028): a page of messages must not hold
 * the photos, so a part's bytes are read through [MessageRepository.readPart][id] only when its message is written.
 *
 * @property text the words, for a text part (the provider keeps them in a column); null for anything else.
 */
data class ExportablePart(
    val id: Long,
    val sequence: Int,
    val contentType: String,
    val name: String?,
    val contentLocation: String?,
    val contentId: String?,
    val charset: Int,
    val text: String?,
)

/**
 * A multimedia message as a backup needs it (step 2.7d, ADR-0028): the fields an SMS-shaped [Message] does not carry
 * (the carrier's `Message-ID`, the subject, every address and its type, each part's name and id).
 *
 * @property date epoch milliseconds (the provider keeps seconds).
 * @property dateSent epoch milliseconds, or null when the sender's network did not say.
 * @property box the provider's raw `msg_box`: 1 inbox, 2 sent, 3 drafts, 4 outbox.
 * @property messageType the provider's raw `m_type`: 132 retrieve-conf, 128 send-req. A waiting notification (130) is
 *   never exported.
 */
data class ExportableMms(
    val id: Long,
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
    val parts: List<ExportablePart>,
) {
    override fun toString(): String = "ExportableMms(id=$id, parts=${parts.size})"
}
