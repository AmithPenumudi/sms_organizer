package app.smsorganizer.core.model

/**
 * The stages of a cold open that are timed (step 2.8k, TC-PERF-06). A closed list on purpose: a stage is one of
 * these and nothing else, so a line cannot carry free text.
 */
enum class PerfStage(
    val label: String,
) {
    /** `MainActivity.onCreate` ran. */
    ActivityCreated("activity.created"),

    /** The encrypted database object was built (Keystore read, native library load, Room build). */
    DbOpen("db.open"),

    /** The first value of each of the inbox's five sources, from when the inbox was first collected. */
    FirstProvider("first.provider"),
    FirstBlocked("first.blocked"),
    FirstCategories("first.categories"),
    FirstOverrides("first.overrides"),
    FirstOrganised("first.organised"),

    /** The inbox's first emission: every source has answered. */
    FirstInbox("first.inbox"),

    /** Filling blank provider snippets from the newest message of each blank thread. */
    DerivePreviews("derive.previews"),
}

/** What a stage may report besides time: a number of things. Never a thing itself. */
enum class PerfCount(
    val label: String,
) {
    Rows("rows"),
    Blank("blank"),
    Cached("cached"),
}

/**
 * Where stage timings go (step 2.8k). **Durations and counts only**: [PerfStage] and [PerfCount] are closed lists
 * and the values are numbers, so there is nowhere to put a body, a snippet, a phone number or a thread identifier
 * (CLAUDE.md; docs/10 §4 rule 12). Off unless the debug build installs one.
 */
fun interface StageTrace {
    fun stage(
        stage: PerfStage,
        elapsedMs: Long,
        counts: Map<PerfCount, Int>,
    )

    companion object {
        /** What a build that ships has: it records nothing. */
        val Off = StageTrace { _, _, _ -> }
    }
}

/** [StageTrace.stage] with no counts. */
fun StageTrace.stage(
    stage: PerfStage,
    elapsedMs: Long,
) = stage(stage, elapsedMs, emptyMap())
