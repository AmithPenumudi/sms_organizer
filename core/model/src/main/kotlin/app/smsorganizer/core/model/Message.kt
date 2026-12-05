package app.smsorganizer.core.model

/**
 * One message from `content://sms` (`04-data-storage.md` §2).
 *
 * [timestamp] is always epoch milliseconds. The provider is not consistent about
 * that -- SMS `date` is milliseconds and MMS `date` is seconds -- so the unit is
 * settled in the data source and never leaves it ambiguous.
 *
 * [box] and [delivery] answer two different questions -- did it leave this
 * phone, and did it reach the other one -- and the provider keeps them in two
 * columns. Collapsing them would offer a Retry button for a message sitting on
 * the recipient's phone.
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
    val delivery: DeliveryStatus = DeliveryStatus.NONE,
) {
    companion object {
        /** `sub_id` is -1 on single-SIM phones (`04-data-storage.md` §2). */
        const val UNKNOWN_SUBSCRIPTION = -1
    }
}
