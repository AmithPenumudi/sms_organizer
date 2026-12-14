package app.smsorganizer.feature.settings

import app.smsorganizer.core.model.ThemePreference

/**
 * Semantics tags the Settings tests match on. Here rather than in the tests, so
 * renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object SettingsTestTags {
    const val SCHEDULED_STORAGE = "settings:scheduledStorage"
    const val BACK = "settings:back"

    /** FR-S8's switches, their day presets and the confirmation (step 2.3c, ADR-0021). */
    const val CLEAN_OTP = "settings:cleanOtp"
    const val CLEAN_PROMO = "settings:cleanPromo"
    const val CLEAN_CONFIRM = "settings:cleanConfirm"
    const val CLEAN_CONFIRM_BODY = "settings:cleanConfirmBody"
    const val CLEAN_CONFIRM_YES = "settings:cleanConfirmYes"
    const val CLEAN_CONFIRM_NO = "settings:cleanConfirmNo"
    const val CLEAN_CHECK_FAILED = "settings:cleanCheckFailed"

    fun cleanOtpDays(days: Int) = "settings:cleanOtp:$days"

    fun cleanPromoDays(days: Int) = "settings:cleanPromo:$days"

    /** FR-S11's switch. */
    const val MASK_OTP = "settings:maskOtp"

    /** The radio group itself, which is what carries the selection semantics. */
    const val THEME_GROUP = "settings:theme"

    /**
     * One theme choice, named by the preference it sets rather than by its
     * label: the label is a string resource that translation will change and
     * the preference is not.
     */
    fun theme(theme: ThemePreference) = "settings:theme:${theme.name}"
}
