package app.smsorganizer.feature.onboarding

/**
 * Immutable state of the onboarding screen (docs/03 §2).
 *
 * @param isDefaultSmsApp whether this app currently holds the SMS role (FR-M1).
 * @param isSmsRoleAvailable false on a device that has no default SMS app to
 *   give, where there is nothing to ask for.
 */
data class OnboardingUiState(
    val isDefaultSmsApp: Boolean = false,
    val isSmsRoleAvailable: Boolean = true,
) {
    /**
     * FR-M13: with the role not held, the app is read-only -- it shows a banner
     * and everything that writes is disabled. There is nothing to disable yet in
     * phase 1.1; sending is gated in step 1.4 and deleting in step 1.6, both off
     * this flag.
     */
    val isReadOnly: Boolean get() = !isDefaultSmsApp

    /** Asking only makes sense if the device has the role and we do not hold it. */
    val canRequestDefaultSmsApp: Boolean get() = isReadOnly && isSmsRoleAvailable
}

/** What the user can do on the onboarding screen; events go down (docs/03 §3). */
sealed interface OnboardingEvent {
    /** "Set as default SMS app" -- the role request itself (FR-M1). */
    data object RequestDefaultSmsApp : OnboardingEvent
}
