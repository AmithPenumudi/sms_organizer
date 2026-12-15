package app.smsorganizer.core.model

/**
 * FR-P1: the optional app lock. Off by default (TC-LOCK-01).
 *
 * [graceSeconds] is how long the app may be out of sight before coming back asks again; 0 means
 * every time. Only the values in [GRACE_CHOICES] are offered, and [coerced] turns any other stored
 * number into [DEFAULT_GRACE_SECONDS] -- **not** into 0 and not into something large: a stored value
 * nobody offered (a downgrade, an edited file) must not silently become "ask every time" or "never ask".
 */
data class AppLockSettings(
    val enabled: Boolean = false,
    val graceSeconds: Int = DEFAULT_GRACE_SECONDS,
) {
    /** These settings with a grace period the screen could have offered. */
    fun coerced(): AppLockSettings =
        if (graceSeconds in
            GRACE_CHOICES
        ) {
            this
        } else {
            copy(graceSeconds = DEFAULT_GRACE_SECONDS)
        }

    /**
     * Whether an absence of [elapsedMillis] is long enough to ask again. Strictly **longer** than the
     * grace period: coming back exactly on the line is still inside it. "Every time" (0) asks after
     * any absence at all, including one too short to measure.
     */
    fun hasExpiredAfter(elapsedMillis: Long): Boolean =
        graceSeconds == 0 || elapsedMillis > graceSeconds * MILLIS_PER_SECOND

    companion object {
        const val DEFAULT_GRACE_SECONDS = 60

        /** Every time, 30 s, 1 min, 5 min, 15 min. */
        val GRACE_CHOICES = listOf(0, 30, 60, 300, 900)

        /**
         * What an unreadable settings file means for the lock: **on**. Every other preference reads
         * an unreadable file as its default, which for this one would open the app to anyone holding
         * the phone; failing closed costs one prompt, and the user can always answer it.
         */
        val UNREADABLE = AppLockSettings(enabled = true)

        private const val MILLIS_PER_SECOND = 1000L
    }
}
