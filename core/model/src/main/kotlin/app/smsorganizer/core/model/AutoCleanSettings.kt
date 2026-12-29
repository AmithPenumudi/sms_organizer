package app.smsorganizer.core.model

/**
 * FR-S8's two independent switches, each with its own N (ADR-0021). Both off by default.
 *
 * The minimums are **enforced here**, not only in the screen: a stored value below
 * one (a file edited, a later version, a bug) is lifted to it by [coerced], so no
 * path can ask the cleaner for "older than zero days".
 */
data class AutoCleanSettings(
    val otpEnabled: Boolean = false,
    val otpDays: Int = DEFAULT_OTP_DAYS,
    val promoEnabled: Boolean = false,
    val promoDays: Int = DEFAULT_PROMO_DAYS,
    /**
     * The user has confirmed a count that included the Blocked folder (step 2.17). Until then a run leaves
     * Blocked alone: a switch turned on before that step was consented to for less.
     */
    val blockedCountSeen: Boolean = false,
) {
    /** Either switch is on: whether the daily work is queued at all. */
    val anyEnabled: Boolean get() = otpEnabled || promoEnabled

    /**
     * The age past which a message in the Blocked folder goes (step 2.17), or null when neither switch is on.
     * **The longer** of the ages in use: deleting there is by age alone, so where two are set the smaller
     * deletion is taken.
     */
    val blockedDays: Int?
        get() = listOfNotNull(otpDays.takeIf { otpEnabled }, promoDays.takeIf { promoEnabled }).maxOrNull()

    /** These settings with each N lifted to its minimum. */
    fun coerced(): AutoCleanSettings =
        copy(otpDays = otpDays.coerceAtLeast(MIN_OTP_DAYS), promoDays = promoDays.coerceAtLeast(MIN_PROMO_DAYS))

    /**
     * Whether moving from `this` to [next] can delete messages the user has **not
     * yet been shown the count of**: a switch going on, or N going down on a switch
     * that is on, or [blockedDays] going down -- which switching off the longer switch does. Changes that shrink
     * the set need no confirmation (ADR-0021).
     */
    fun isEnlargedBy(next: AutoCleanSettings): Boolean =
        (next.otpEnabled && (!otpEnabled || next.otpDays < otpDays)) ||
            (next.promoEnabled && (!promoEnabled || next.promoDays < promoDays)) ||
            shortensBlockedAge(next)

    private fun shortensBlockedAge(next: AutoCleanSettings): Boolean {
        val before = blockedDays
        val after = next.blockedDays
        return before != null && after != null && after < before
    }

    companion object {
        const val DEFAULT_OTP_DAYS = 7
        const val MIN_OTP_DAYS = 1
        const val DEFAULT_PROMO_DAYS = 30
        const val MIN_PROMO_DAYS = 7

        /** The values the screen offers: presets, because a free number field is a typo away from "1". */
        val OTP_DAY_CHOICES = listOf(1, 3, 7, 14, 30)
        val PROMO_DAY_CHOICES = listOf(7, 14, 30, 60, 90)
    }
}
