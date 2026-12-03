package app.smsorganizer.core.classifier

/**
 * Loads the committed synthetic corpus used by TC-CL-15.
 *
 * It lives in this module's test resources, not in `core:testing`, because
 * `core:testing` sits above `core:domain`, which depends on this module -- a
 * loader there could not be used from here without a dependency cycle. See
 * docs/05-classification.md §9.
 *
 * Every row is invented. Real messages never enter the repository (CLAUDE.md).
 */
object GoldenCorpus {
    private const val RESOURCE = "/corpus/sample-anonymised.csv"

    fun load(): List<CorpusCsv.Row> {
        val text =
            checkNotNull(GoldenCorpus::class.java.getResourceAsStream(RESOURCE)) {
                "Missing test resource $RESOURCE"
            }.bufferedReader().use { it.readText() }

        return CorpusCsv.parse(text)
    }
}
