package app.smsorganizer.feature.settings

/**
 * Semantics tags the Blocked folder's tests match on. Here rather than in the
 * tests, so renaming one breaks compilation instead of quietly making a test
 * assert nothing.
 */
object BlockedTestTags {
    const val BLOCKED_LIST = "blocked:list"
    const val LOADING = "blocked:loading"
    const val EMPTY = "blocked:empty"
    const val BACK = "blocked:back"

    fun row(threadId: Long) = "blocked:conversation:$threadId"

    fun unblock(threadId: Long) = "blocked:unblock:$threadId"
}
