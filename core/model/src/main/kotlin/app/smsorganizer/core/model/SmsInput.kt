package app.smsorganizer.core.model

/**
 * Everything the classifier is allowed to see about one message
 * (docs/05-classification.md §2). No Android types, no I/O: classification is a
 * pure function of this.
 *
 * @param address the raw sender as the provider gives it, e.g. "AX-HDFCBK-T",
 *   "+91 98765 43210" or "56767".
 * @param isContact whether the sender is in the user's contacts.
 * @param senderOverride a category the user pinned to this sender, if any.
 */
data class SmsInput(
    val address: String,
    val body: String,
    val isContact: Boolean = false,
    val senderOverride: Category? = null,
)
