package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput

/**
 * Measures the rules classifier against a labelled corpus (docs/05 §9, TC-CL-16).
 *
 * Lives in the test source set because it is an instrument, not a feature: it is
 * never part of the app. The real corpus is passed to `accuracyTest` by path and
 * stays outside git.
 *
 * [Report.format] prints counts, row numbers and sender *kinds* only -- never a
 * body, an address or an extracted code. The output is meant to be pasted into a
 * pull request (docs/07 §6), and an anonymised body is still derived from a real
 * message (CLAUDE.md). A row is found by its number in the local corpus file.
 */
object Accuracy {
    /** docs/05 §9: rules-only accuracy must reach this in phase 0. */
    const val RULES_ONLY_GATE = 0.80

    data class ReasonStats(
        val correct: Int,
        val total: Int,
    )

    data class Mismatch(
        val row: Int,
        val senderKind: SenderKind,
        val expected: Category,
        val actual: Category,
        val reason: Reason,
    )

    data class Report(
        val total: Int,
        val correctCategories: Int,
        val confusion: Map<Category, Map<Category, Int>>,
        val byReason: Map<Reason, ReasonStats>,
        val mismatches: List<Mismatch>,
        val otpExpected: Int,
        val otpCorrect: Int,
        val otpFalsePositives: Int,
    ) {
        val categoryAccuracy: Double
            get() = if (total == 0) 0.0 else correctCategories.toDouble() / total

        fun countOf(
            expected: Category,
            actual: Category,
        ): Int = confusion[expected]?.get(actual) ?: 0

        fun format(): String =
            buildString {
                appendLine("Rules-only accuracy: ${percent(categoryAccuracy)} ($correctCategories/$total)")
                appendLine(
                    "Phase 0 gate ${percent(RULES_ONLY_GATE)}: " +
                        if (categoryAccuracy >= RULES_ONLY_GATE) "met" else "NOT met",
                )
                appendLine("OTP: $otpCorrect of $otpExpected extracted exactly, $otpFalsePositives false positive(s)")
                appendLine()
                appendConfusion()
                appendByReason()
                appendMismatches()
            }

        private fun StringBuilder.appendConfusion() {
            appendLine("Confusion matrix (down = labelled, across = classified):")
            val width = Category.entries.maxOf { it.name.length }
            appendLine("  ${"".padEnd(width)}  ${Category.entries.joinToString("  ") { it.name.padEnd(width) }}")
            for (expected in Category.entries) {
                val cells =
                    Category.entries.joinToString("  ") {
                        countOf(expected, it).toString().padEnd(width)
                    }
                appendLine("  ${expected.name.padEnd(width)}  $cells")
            }
            appendLine()
        }

        private fun StringBuilder.appendByReason() {
            appendLine("By reason (which signal decided, and how often it was right):")
            for ((reason, stats) in byReason.entries.sortedByDescending { it.value.total }) {
                val share = if (stats.total == 0) 0.0 else stats.correct.toDouble() / stats.total
                appendLine("  ${reason.name.padEnd(14)} ${stats.correct}/${stats.total}  ${percent(share)}")
            }
            appendLine()
        }

        private fun StringBuilder.appendMismatches() {
            if (mismatches.isEmpty()) {
                appendLine("No misclassified rows.")
                return
            }
            appendLine("Misclassified rows -- look each up by number in your local corpus:")
            for (mismatch in mismatches) {
                appendLine(
                    "  row ${mismatch.row}: ${mismatch.senderKind} labelled ${mismatch.expected}, " +
                        "classified ${mismatch.actual} by ${mismatch.reason}",
                )
            }
        }

        private fun percent(value: Double): String = "%.1f%%".format(value * 100)
    }

    fun evaluate(
        rows: List<CorpusCsv.Row>,
        classifier: Classifier,
    ): Report {
        var correct = 0
        var otpExpected = 0
        var otpCorrect = 0
        var otpFalsePositives = 0
        val confusion = mutableMapOf<Category, MutableMap<Category, Int>>()
        val byReason = mutableMapOf<Reason, ReasonStats>()
        val mismatches = mutableListOf<Mismatch>()

        for (row in rows) {
            val result = classifier.classify(SmsInput(row.address, row.body))
            val hit = result.category == row.expectedCategory
            if (hit) correct++

            confusion
                .getOrPut(row.expectedCategory) { mutableMapOf() }
                .merge(result.category, 1, Int::plus)
            byReason.merge(result.reason, ReasonStats(correct = if (hit) 1 else 0, total = 1)) { old, new ->
                ReasonStats(old.correct + new.correct, old.total + new.total)
            }
            if (!hit) {
                mismatches +=
                    Mismatch(
                        row = row.number,
                        senderKind = SenderParser.parse(row.address).kind,
                        expected = row.expectedCategory,
                        actual = result.category,
                        reason = result.reason,
                    )
            }

            when {
                row.expectedOtp != null -> {
                    otpExpected++
                    if (result.otp == row.expectedOtp) otpCorrect++
                }

                result.otp != null -> {
                    otpFalsePositives++
                }
            }
        }

        return Report(
            total = rows.size,
            correctCategories = correct,
            confusion = confusion,
            byReason = byReason,
            mismatches = mismatches,
            otpExpected = otpExpected,
            otpCorrect = otpCorrect,
            otpFalsePositives = otpFalsePositives,
        )
    }
}
