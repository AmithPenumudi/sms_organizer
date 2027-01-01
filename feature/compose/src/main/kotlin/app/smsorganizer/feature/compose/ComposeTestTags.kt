package app.smsorganizer.feature.compose

/**
 * Semantics tags the new-message tests match on. Here rather than in the tests,
 * so renaming one breaks compilation instead of quietly making a test assert
 * nothing. The composer's own tags belong to the shared component
 * (`ComposerTestTags`).
 */
object ComposeTestTags {
    const val SEND_FAILURE = "compose:sendFailure"
    const val OPEN_FAILED = "compose:openFailed"
    const val RECIPIENT = "compose:recipient"
    const val BACK = "compose:back"
    const val PICK_CONTACT = "compose:pickContact"
}
