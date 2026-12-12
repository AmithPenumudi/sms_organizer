package app.smsorganizer.core.model

/**
 * Where the inbox scan has got to (`04-data-storage.md` §3, `scan_state`).
 *
 * The checkpoint is **per table**, because `content://sms` and `content://mms`
 * both count `_id` from 1 and one number cannot say how far through both a scan
 * is (docs/04 §3). [classifierVersion] is the rules that were running: a scan
 * from an older version is not a scan of today's rules, and starts again.
 *
 * @param completedAt epoch milliseconds, or null while the scan is unfinished.
 *   "No completed scan" is the one condition under which a scan is started --
 *   on every launch, not only the first, because a database recreated on the
 *   fiftieth launch has no completed scan either (ADR-0016).
 */
data class ScanState(
    val lastSmsId: Long,
    val lastMmsId: Long,
    val classifierVersion: Int,
    val completedAt: Long?,
)
