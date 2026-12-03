package app.smsorganizer.core.model

/**
 * The classifier's verdict for one message (docs/02-architecture.md §3.2).
 *
 * @param category which tab the message belongs in.
 * @param reason how that was decided, for the "Why this category?" sheet.
 * @param confidence 0..1, stored in `message_label.confidence`. Rules are
 *   deterministic, so they report how strong the signal was, not a probability.
 * @param otp the one-time password found in the body, or null. Drives the Copy OTP
 *   notification action (FR-S4).
 */
data class Classification(
    val category: Category,
    val reason: Reason,
    val confidence: Float,
    val otp: String? = null,
)
