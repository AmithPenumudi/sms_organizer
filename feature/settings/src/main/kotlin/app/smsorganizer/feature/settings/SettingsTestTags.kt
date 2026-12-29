package app.smsorganizer.feature.settings

import app.smsorganizer.core.model.MessageChannelId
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
    const val CLEAN_REVIEW_BLOCKED = "settings:cleanReviewBlocked"
    const val CLEAN_NEEDS_CONTACTS = "settings:cleanNeedsContacts"

    fun cleanOtpDays(days: Int) = "settings:cleanOtp:$days"

    fun cleanPromoDays(days: Int) = "settings:cleanPromo:$days"

    /** Backup (FR-B1, FR-B4, step 2.7a). */
    const val BACKUP = "settings:backup"
    const val BACKUP_BACK = "backup:back"
    const val BACKUP_EXPORT = "backup:export"
    const val BACKUP_IMPORT = "backup:import"
    const val BACKUP_USE_PASSPHRASE = "backup:usePassphrase"
    const val BACKUP_PASSPHRASE_BODY = "backup:passphraseBody"
    const val BACKUP_PASSPHRASE_FIRST = "backup:passphraseFirst"
    const val BACKUP_PASSPHRASE_SECOND = "backup:passphraseSecond"
    const val BACKUP_PASSPHRASE_PROBLEM = "backup:passphraseProblem"
    const val BACKUP_PASSPHRASE_SUBMIT = "backup:passphraseSubmit"
    const val BACKUP_PASSPHRASE_CANCEL = "backup:passphraseCancel"
    const val BACKUP_IMPORT_NOT_DEFAULT = "backup:importNotDefault"
    const val BACKUP_WARNING = "backup:warning"
    const val BACKUP_WARNING_ACCEPT = "backup:warningAccept"
    const val BACKUP_WARNING_DECLINE = "backup:warningDecline"
    const val BACKUP_PROGRESS = "backup:progress"
    const val BACKUP_RESULT = "backup:result"
    const val BACKUP_MMS_LEFT_OUT = "backup:mmsLeftOut"
    const val BACKUP_PARTS_LEFT_OUT = "backup:partsLeftOut"
    const val BACKUP_FAILED = "backup:failed"

    /** FR-S11's switch. */
    const val MASK_OTP = "settings:maskOtp"

    /** FR-S12's per-channel switches, and the one row that has none (step 2.10). */
    const val NOTIFICATIONS_APP_BLOCKED = "settings:notifications:appBlocked"
    const val NOTIFICATIONS_SEND_FAILED = "settings:notifications:sendFailed"
    const val NOTIFICATIONS_EXPLANATION = "settings:notifications:explanation"

    /** The switch row for one channel, by the channel's name rather than its translated label. */
    fun channel(channel: MessageChannelId) = "settings:notifications:${channel.name}"

    /** The note under a row saying Android has that channel turned off. */
    fun channelBlocked(channel: MessageChannelId) = "settings:notifications:${channel.name}:blocked"

    /** The radio group itself, which is what carries the selection semantics. */
    const val THEME_GROUP = "settings:theme"

    /**
     * One theme choice, named by the preference it sets rather than by its
     * label: the label is a string resource that translation will change and
     * the preference is not.
     */
    fun theme(theme: ThemePreference) = "settings:theme:${theme.name}"
}
