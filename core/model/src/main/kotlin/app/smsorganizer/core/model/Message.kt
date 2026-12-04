package app.smsorganizer.core.model

/**
 * One message from `content://sms` (`04-data-storage.md` §2).
 *
 * [timestamp] is always epoch milliseconds. The provider is not consistent about
 * that -- SMS `date` is milliseconds and MMS `date` is seconds -- so the unit is
 * settled in the data source and never leaves it ambiguous.
 */
data class Message(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val box: MessageBox,
    val isRead: Boolean,
    val subscriptionId: Int = UNKNOWN_SUBSCRIPTION,
) {
    companion object {
        /** `sub_id` is -1 on single-SIM phones (`04-data-storage.md` §2). */
        const val UNKNOWN_SUBSCRIPTION = -1
    }
}
