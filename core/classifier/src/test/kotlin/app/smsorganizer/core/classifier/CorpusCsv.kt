package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads a labelled corpus in the format docs/05-classification.md §9 defines:
 * `address,body,expected_category,expected_otp`.
 *
 * Shared by the committed synthetic corpus ([GoldenCorpus]) and by the real
 * labelled corpus that `accuracyTest` reads from a path, so that both agree about
 * what a row is. A second, slightly different reader is how an accuracy figure
 * ends up measuring the reader rather than the classifier.
 *
 * Errors name the row number and never the body: a malformed corpus is reported
 * to a human who has the file in front of them, and bodies stay out of logs and
 * out of anything pasted into a pull request (CLAUDE.md).
 */
object CorpusCsv {
    private const val COLUMNS = 4

    data class Row(
        /** 1-based line as a spreadsheet shows it, so row 2 is the first data row. */
        val number: Int,
        val address: String,
        val body: String,
        val expectedCategory: Category,
        val expectedOtp: String?,
    )

    fun read(path: Path): List<Row> = parse(Files.readString(path))

    fun parse(text: String): List<Row> =
        splitRecords(text)
            .map(::splitFields)
            .withIndex()
            // The first record is the header row.
            .drop(1)
            .filter { (_, fields) -> fields.any { it.isNotBlank() } }
            .map { (index, fields) -> row(index + 1, fields) }

    private fun row(
        number: Int,
        fields: List<String>,
    ): Row {
        require(fields.size >= COLUMNS) {
            "row $number has ${fields.size} columns, expected $COLUMNS"
        }
        val name = fields[2].trim()
        val category =
            requireNotNull(Category.entries.firstOrNull { it.name == name }) {
                "row $number: expected_category '$name' is not one of " +
                    Category.entries.joinToString { it.name }
            }
        return Row(
            number = number,
            address = fields[0],
            body = fields[1],
            expectedCategory = category,
            expectedOtp = fields[3].ifBlank { null },
        )
    }

    /**
     * Splits on the newlines that are not inside a quoted field.
     *
     * `tools/corpus/anonymise.py` emits multi-line bodies, and splitting the file
     * into lines first tore such a row in half and read the remainder as a record
     * with a message body in the address column.
     */
    private fun splitRecords(text: String): List<String> {
        val records = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false

        for (char in text) {
            // A doubled quote toggles twice, leaving the state unchanged, and both
            // characters reach splitFields, which un-escapes them.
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
