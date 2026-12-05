package app.smsorganizer.core.designsystem

/**
 * Semantics tags for the shared composer, matched on by the tests of every
 * screen that holds one. Here rather than in those tests, so renaming one
 * breaks compilation instead of quietly making a test assert nothing.
 */
object ComposerTestTags {
    const val DRAFT = "composer:draft"
    const val SEND = "composer:send"
    const val SIM_PICKER = "composer:simPicker"

    /** One SIM in the open picker, by the subscription id it would send on. */
    fun simOption(subscriptionId: Int) = "composer:sim:$subscriptionId"
}
