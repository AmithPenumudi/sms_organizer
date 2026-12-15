package app.smsorganizer

/** Semantics tags of the lock screen (FR-P1, step 2.8): a rename breaks the tests that match on them. */
object LockGateTestTags {
    const val LOCKED = "lock:locked"
    const val UNLOCK = "lock:unlock"
    const val NEEDS_SCREEN_LOCK = "lock:needsScreenLock"
    const val UNAVAILABLE = "lock:unavailable"
    const val RETRY = "lock:retry"
}
