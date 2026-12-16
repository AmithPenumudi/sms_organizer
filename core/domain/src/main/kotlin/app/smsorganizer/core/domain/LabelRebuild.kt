package app.smsorganizer.core.domain

/**
 * Throws away what the scan derived and makes the scan run again (step 2.8f, ADR-0034): **one transaction**, so either
 * all of
 * it happens or none of it does.
 *
 * It names `message_label`, the cache columns of `conversation_meta` and `scan_state`, and nothing else. There is no
 * method
 * here that reaches a sender's override, a block, a pin, an archive or a mute: those are user choices that nothing can
 * rebuild, and `MessageLabeller` re-reads the overrides from `sender_profile` when the scan runs again.
 */
interface LabelRebuild {
    /**
     * Deletes every label, nulls every cached category, and resets the scan to the start for [classifierVersion] with
     * no
     * completion time, so the ordinary scan (and its progress) runs again.
     */
    suspend fun discardLabelsAndRestartScan(classifierVersion: Int)
}
