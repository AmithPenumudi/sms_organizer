package app.smsorganizer.core.model

/**
 * One SMS read from a backup file, to be written into the provider as it was (FR-B2, step 2.7b).
 *
 * Unlike [IncomingSms] it carries its own **date**, **box** and **read** state: history is not an arrival, and a
 * restored
 * message keeps the time it was sent or received, not the time it was restored.
 *
 * @property dateSent null when the file has none or says zero, which is how the provider says "not known".
 */
data class ImportedSms(
    val address: String,
    val body: String,
    val date: Long,
    val dateSent: Long?,
    val box: MessageBox,
    val isRead: Boolean,
    val subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
) : ImportedMessage
