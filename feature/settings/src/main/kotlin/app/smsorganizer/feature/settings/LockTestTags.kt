package app.smsorganizer.feature.settings

/** Test tags for FR-P1's section, kept beside it so this step edits no shared file (step 2.8). */
object LockTestTags {
    const val SWITCH = "settings:appLock"
    const val NEEDS_SCREEN_LOCK = "settings:appLockNeedsScreenLock"
    const val UNAVAILABLE = "settings:appLockUnavailable"
    const val EXPLANATION = "settings:appLockExplanation"

    fun grace(seconds: Int) = "settings:appLock:$seconds"
}
