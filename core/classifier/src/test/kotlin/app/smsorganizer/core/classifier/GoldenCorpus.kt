package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category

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

    data class Row(
        val address: String,
        val body: String,
        val expectedCategory: Category,
        val expectedOtp: String?,
    )

    fun load(): List<Row> {
        val text =
            checkNotNull(GoldenCorpus::class.java.getResourceAsStream(RESOURCE)) {
                "Missing test resource $RESOURCE"
            }.bufferedReader().use { it.readText() }

        return text
            .lineSequence()
            .drop(1)
            .filter { it.isNotBlank() }
            .map { line ->
                val fields = splitCsvLine(line)
                Row(
                    address = fields[0],
                    body = fields[1],
                    expectedCategory = Category.valueOf(fields[2]),
                    expectedOtp = fields[3].ifBlank { null },
                )
            }.toList()
    }

    /**
     * Minimal CSV reader: fields may be quoted, and a quoted field may contain
     * commas. Doubled quotes inside a quoted field are an escaped quote. That is
     * the whole of RFC 4180 this corpus uses, and a dependency for it would be
     * more code than this.
     */
    private fun splitCsvLine(line: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var index = 0

        while (index < line.length) {
            val char = line[index]
            when {
                inQuotes && char == '"' && line.getOrNull(index + 1) == '"' -> {
                    current.append('"')
                    index++
                }

                char == '"' -> {
                    inQuotes = !inQuotes
                }

                char == ',' && !inQuotes -> {
                    fields += current.toString()
                    current.clear()
                }

                else -> {
                    current.append(char)
                }
            }
            index++
        }
        fields += current.toString()
        return fields
    }
}
