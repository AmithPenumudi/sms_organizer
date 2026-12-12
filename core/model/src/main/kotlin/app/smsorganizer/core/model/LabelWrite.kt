package app.smsorganizer.core.model

/**
 * A label to store, and the date of the message it labels.
 *
 * The date is **not** part of [MessageLabel] and is not stored on it: it is what
 * the conversation's cached category is ordered by (docs/05 §7, ADR-0017), and a
 * field on the label that was never written back would be a label that lies when
 * it is read.
 *
 * @param messageDate epoch milliseconds, the message's own `date`.
 */
data class LabelWrite(
    val label: MessageLabel,
    val messageDate: Long,
)
