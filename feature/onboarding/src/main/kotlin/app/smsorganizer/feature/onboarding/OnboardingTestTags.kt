package app.smsorganizer.feature.onboarding

/**
 * Semantics tags the instrumented role tests (TC-ROLE-02/03, docs/07 §3.5) match
 * on. They are here rather than in the test so that renaming a string in the UI
 * breaks compilation instead of silently making a test assert nothing.
 */
object OnboardingTestTags {
    const val READ_ONLY_BANNER = "onboarding:readOnlyBanner"
    const val SET_DEFAULT_BUTTON = "onboarding:setDefaultButton"
    const val IS_DEFAULT_CONFIRMATION = "onboarding:isDefaultConfirmation"
}
