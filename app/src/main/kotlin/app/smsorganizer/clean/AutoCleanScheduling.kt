package app.smsorganizer.clean

import app.smsorganizer.core.model.AutoCleanSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Keeps the daily work queued exactly while a switch is on (FR-S8): queued when the
 * first switch goes on (and at process start if one already is), cancelled when the
 * last goes off. Collected for the life of the process, which costs nothing between
 * changes: a settings flow is pushed to, not polled (NFR-5).
 *
 * @param enqueue idempotent (`KEEP`), so a second `true` does not restart the clock.
 */
internal suspend fun keepAutoCleanScheduled(
    settings: Flow<AutoCleanSettings>,
    enqueue: () -> Unit,
    cancel: () -> Unit,
) {
    settings
        .map { it.anyEnabled }
        .distinctUntilChanged()
        .collect { enabled -> if (enabled) enqueue() else cancel() }
}
