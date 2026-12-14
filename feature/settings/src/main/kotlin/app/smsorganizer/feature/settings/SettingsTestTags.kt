package app.smsorganizer.feature.settings

import app.smsorganizer.core.model.ThemePreference

/**
 * Semantics tags the Settings tests match on. Here rather than in the tests, so
 * renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object SettingsTestTags {
    const val BACK = "settings:back"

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
