package app.smsorganizer.core.model

/**
 * The three inbox tabs (docs/01-requirements.md FR-S1, docs/05-classification.md §1).
 *
 * OTP is deliberately not a category: it is a flag on a [Classification], because a
 * one-time password is a kind of transactional message, not a separate place to look.
 * SPAM arrives in phase 5 as a fourth value; `message_label.category` is a TEXT
 * column, so adding it costs a CLASSIFIER_VERSION bump and nothing else.
 */
enum class Category {
    PERSONAL,
    TRANSACTIONAL,
    PROMOTIONAL,
}
