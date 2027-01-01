package app.smsorganizer.core.model

/**
 * How long an outgoing message may wait for the radio's answer. Answers arrive in seconds or minutes, a refusal for no
 * service included, so after an hour none is coming (step 2.33).
 */
const val SEND_STALLED_AFTER_MS: Long = 60 * 60 * 1_000

/**
 * Still "sending" past [SEND_STALLED_AFTER_MS]. **It may or may not have gone**: only the answer is known to be lost,
 * so nothing sends it again without the user asking.
 */
fun Message.isStalledSend(now: Long): Boolean =
    (box == MessageBox.OUTBOX || box == MessageBox.QUEUED) && now - timestamp >= SEND_STALLED_AFTER_MS
