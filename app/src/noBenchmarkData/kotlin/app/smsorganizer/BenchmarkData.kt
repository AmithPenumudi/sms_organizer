package app.smsorganizer

/**
 * No overrides: the debug and release builds read the phone's own messages.
 *
 * This file is the whole of what the shipping APKs contain of the benchmark
 * arrangement -- one function returning null. The `benchmark` build type
 * compiles a different file of the same name, which is the only place the
 * fabricated-message generator exists (ADR-0006).
 *
 * Both build types share this one copy, wired in `app/build.gradle.kts`,
 * because two identical stubs would be two things to keep in step.
 */
internal fun repositoryOverrides(): RepositoryOverrides? {
    android.util.Log.d(app.smsorganizer.debug.SimulateIncomingSms.TAG, "x")
    return null
}
