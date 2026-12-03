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

        return parseCsv(text)
            .drop(1)
            .filter { fields -> fields.any { it.isNotBlank() } }
            .map { fields ->
                Row(
                    address = fields[0],
                    body = fields[1],
                    expectedCategory = Category.valueOf(fields[2]),
                    expectedOtp = fields[3].ifBlank { null },
                )
            }
    }

    /**
     * Minimal RFC 4180 reader: fields may be quoted, a quoted field may hold
     * commas **and newlines**, and a doubled quote inside a quoted field is an
     * escaped quote. That is the whole of the format this corpus uses, and a
     * dependency for it would be more code than this.
     *
     * In two passes, because one combined loop was past detekt's complexity bar
     * and harder to read than the thing it was doing.
     */
    private fun parseCsv(text: String): List<List<String>> = splitRecords(text).map(::splitFields)

    /**
     * Splits on the newlines that are not inside a quoted field.
     *
     * This is the whole point of the reader: `tools/corpus/anonymise.py` emits
     * multi-line bodies, and splitting the file into lines first tore such a row
     * in half and read the remainder as a record with a body in the address column.
     */
    private fun splitRecords(text: String): List<String> {
        val records = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false

        for (char in text) {
            // A doubled quote toggles twice, which leaves the state unchanged, and
            // both characters reach splitFields, which un-escapes them.
            when {
                char == '"' -> {
                    inQuotes = !inQuotes
                    current.append(char)
                }

                char == '\n' && !inQuotes -> {
                    records += current.toString()
                    current.clear()
                }

                else -> {
                    current.append(char)
                }
            }
        }
        if (current.isNotBlank()) records += current.toString()
        return records
    }

    /** Splits one record on the commas that are not inside a quoted field. */
    private fun splitFields(record: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var index = 0

        while (index < record.length) {
            val char = record[index]
            when {
                inQuotes && char == '"' && record.getOrNull(index + 1) == '"' -> {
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

                // A CRLF export must not leave a stray carriage return in a field.
                char == '\r' && !inQuotes -> {
                    Unit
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
