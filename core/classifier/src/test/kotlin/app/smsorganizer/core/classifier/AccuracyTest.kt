package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Reason
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Test IDs TC-ACC-01..07 from docs/07-testing.md §3.5: the accuracy report that
 * `accuracyTest` prints for the real labelled corpus (TC-CL-16).
 *
 * The real corpus lives outside git, so what is tested here is the measuring
 * instrument -- the arithmetic, the breakdowns and the privacy of the output.
 * A corpus with a known number of deliberate mistakes stands in for it.
 */
class AccuracyTest {
    private val classifier = Classifier()

    /**
     * Four rows the rules get right and one they cannot: a `-T` header labelled
     * PERSONAL. That is 4/5, which is the gate exactly, so it also pins the
     * boundary.
     */
    private val corpus =
        CorpusCsv.parse(
            """
            address,body,expected_category,expected_otp
            AX-HDFCBK-T,Rs 100 debited from a/c XX1234,TRANSACTIONAL,
            AD-BRAND-P,Flat 50% off shop now,PROMOTIONAL,
            +919876543210,Coming home late,PERSONAL,
            AX-ICICIB-T,482913 is your OTP for login,TRANSACTIONAL,482913
            AX-AXISBK-T,a deliberately mislabelled row,PERSONAL,
            """.trimIndent(),
        )

    @Test
    fun `TC-ACC-01 - counts how many rows the rules get right`() {
        val report = Accuracy.evaluate(corpus, classifier)

        assertThat(report.total).isEqualTo(5)
        assertThat(report.correctCategories).isEqualTo(4)
        assertThat(report.categoryAccuracy).isWithin(0.001).of(0.8)
    }

    @Test
    fun `TC-ACC-02 - 80 percent meets the phase 0 gate, anything less does not`() {
        val report = Accuracy.evaluate(corpus, classifier)

        // docs/05 §9 gates rules-only accuracy at >= 80 %, so exactly 80 passes.
        assertThat(report.categoryAccuracy).isAtLeast(Accuracy.RULES_ONLY_GATE)

        val worse = Accuracy.evaluate(corpus.drop(1), classifier)
        assertThat(worse.categoryAccuracy).isLessThan(Accuracy.RULES_ONLY_GATE)
    }

    @Test
    fun `TC-ACC-03 - a mismatch is identified by row number and sender shape`() {
        val report = Accuracy.evaluate(corpus, classifier)

        assertThat(report.mismatches).hasSize(1)
        val mismatch = report.mismatches.single()
        assertThat(mismatch.row).isEqualTo(6)
        assertThat(mismatch.senderKind).isEqualTo(SenderKind.DLT_HEADER)
        assertThat(mismatch.expected).isEqualTo(Category.PERSONAL)
        assertThat(mismatch.actual).isEqualTo(Category.TRANSACTIONAL)
        assertThat(mismatch.reason).isEqualTo(Reason.DLT_SUFFIX)
    }

    @Test
    fun `TC-ACC-04 - the printed report carries no message body and no address`() {
        // The report is pasted into pull request descriptions (docs/07 §6), and
        // an anonymised body is still derived from a real message (CLAUDE.md).
        val printed = Accuracy.evaluate(corpus, classifier).format()

        assertThat(printed).doesNotContain("a deliberately mislabelled row")
        assertThat(printed).doesNotContain("Coming home late")
        assertThat(printed).doesNotContain("AX-AXISBK-T")
        assertThat(printed).doesNotContain("919876543210")
        assertThat(printed).doesNotContain("482913")
        // It still has to say enough to find the row.
        assertThat(printed).contains("row 6")
    }

    @Test
    fun `TC-ACC-05 - the confusion matrix counts expected against actual`() {
        val report = Accuracy.evaluate(corpus, classifier)

        assertThat(report.countOf(Category.PERSONAL, Category.TRANSACTIONAL)).isEqualTo(1)
        assertThat(report.countOf(Category.PERSONAL, Category.PERSONAL)).isEqualTo(1)
        assertThat(report.countOf(Category.TRANSACTIONAL, Category.TRANSACTIONAL)).isEqualTo(2)
        assertThat(report.countOf(Category.PROMOTIONAL, Category.PROMOTIONAL)).isEqualTo(1)
    }

    @Test
    fun `TC-ACC-06 - the breakdown per reason shows which signal is failing`() {
        val report = Accuracy.evaluate(corpus, classifier)

        // Four rows are decided by the DLT suffix -- including the OTP row, whose
        // -T header outranks the code it carries -- and one of those four is the
        // deliberate mistake. The phone-number row is decided on its own.
        assertThat(report.byReason[Reason.DLT_SUFFIX]).isEqualTo(Accuracy.ReasonStats(correct = 3, total = 4))
        assertThat(report.byReason[Reason.PHONE_NUMBER]).isEqualTo(Accuracy.ReasonStats(correct = 1, total = 1))
    }

    @Test
    fun `TC-ACC-07 - OTP accuracy is reported separately from category accuracy`() {
        val withFalsePositive =
            CorpusCsv.parse(
                """
                address,body,expected_category,expected_otp
                AX-ICICIB-T,482913 is your OTP for login,TRANSACTIONAL,482913
                AX-HDFCBK-T,Your code 9988 was not meant to be an OTP,TRANSACTIONAL,
                """.trimIndent(),
            )

        val report = Accuracy.evaluate(withFalsePositive, classifier)

        assertThat(report.categoryAccuracy).isWithin(0.001).of(1.0)
        assertThat(report.otpExpected).isEqualTo(1)
        assertThat(report.otpCorrect).isEqualTo(1)
        assertThat(report.otpFalsePositives).isEqualTo(1)
    }
}
