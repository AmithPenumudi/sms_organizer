package app.smsorganizer.core.classifier

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * TC-CL-16: rules-only accuracy against the real labelled corpus.
 *
 * Run with the corpus path, never from `check`:
 *
 * ```
 * ./gradlew :core:classifier:accuracyTest -Pcorpus=~/sms-corpus/labelled.csv
 * ```
 *
 * The corpus is derived from real messages, so it stays outside git and CI never
 * sees it (docs/07 §6). Without `-Pcorpus` this skips rather than fails, which is
 * why it is excluded from `test`: a permanent skip in the ordinary suite teaches
 * people to ignore skips.
 *
 * The arithmetic this relies on is covered by `AccuracyTest` in the normal suite,
 * so a corpus is needed to get a *number*, not to know the instrument works.
 */
class CorpusAccuracyTest {
    @Test
    fun `TC-CL-16 - rules-only accuracy on the real labelled corpus`() {
        val property = System.getProperty("corpus").orEmpty().trim()
        assumeTrue(property.isNotEmpty()) {
            "no -Pcorpus=<path> given; see docs/05-classification.md §9"
        }

        val path = resolve(property)
        require(Files.isRegularFile(path)) { "corpus not found at $path" }

        val rows = CorpusCsv.read(path)
        require(rows.isNotEmpty()) { "corpus at $path has no data rows" }

        val report = Accuracy.evaluate(rows, Classifier())

        // The report goes to stdout so it can be pasted into the pull request
        // (docs/07 §6). It carries no body, address or code -- see Accuracy.
        println()
        println(report.format())

        assertWithMessage(
            "rules-only accuracy is below the phase 0 gate in docs/05 §9; " +
                "the breakdown above says which signal is failing",
        ).that(report.categoryAccuracy).isAtLeast(Accuracy.RULES_ONLY_GATE)
    }

    /** `~` is the shell's, not Java's, and docs/05 §9 writes the path with one. */
    private fun resolve(property: String): Path =
        if (property.startsWith("~/")) {
            Path.of(System.getProperty("user.home"), property.removePrefix("~/"))
        } else {
            Path.of(property)
        }
}
