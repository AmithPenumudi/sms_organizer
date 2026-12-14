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

    /** The *schedule* action beside send, and the two steps of its picker (step 2.6b). */
    const val SCHEDULE = "composer:schedule"
    const val PICKER_DATE_NEXT = "composer:picker:dateNext"
    const val PICKER_CONFIRM = "composer:picker:confirm"
    const val SCHEDULE_NOTICE = "composer:scheduleNotice"
    const val PICKER_PAST = "composer:picker:past"
    const val PICKER_EXACT_NOTICE = "composer:picker:exactNotice"
    const val PICKER_EXACT_SETTINGS = "composer:picker:exactSettings"

    /** One SIM in the open picker, by the subscription id it would send on. */
    fun simOption(subscriptionId: Int) = "composer:sim:$subscriptionId"
}
