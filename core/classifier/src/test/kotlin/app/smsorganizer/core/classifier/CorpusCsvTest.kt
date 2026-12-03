package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Files

/**
 * Test IDs TC-COR-01..06 from docs/07-testing.md §3.4.
 *
 * The reader is shared by the committed synthetic corpus and by the real
 * labelled corpus that `accuracyTest` reads from a path, so a bug here would
 * silently corrupt the accuracy numbers rather than fail loudly.
 */
class CorpusCsvTest {
    @Test
    fun `TC-COR-01 - reads the documented four columns`() {
        val rows =
            CorpusCsv.parse(
                """
                address,body,expected_category,expected_otp
                AX-HDFCBK-T,Rs 100 debited,TRANSACTIONAL,
                """.trimIndent(),
            )

        assertThat(rows).hasSize(1)
        assertThat(rows[0].address).isEqualTo("AX-HDFCBK-T")
        assertThat(rows[0].body).isEqualTo("Rs 100 debited")
        assertThat(rows[0].expectedCategory).isEqualTo(Category.TRANSACTIONAL)
        assertThat(rows[0].expectedOtp).isNull()
    }

    @Test
    fun `TC-COR-02 - a quoted body may contain a comma and a newline`() {
        val rows =
            CorpusCsv.parse(
                "address,body,expected_category,expected_otp\n" +
                    "+919876543210,\"Hi, there\nsecond line\",PERSONAL,\n",
            )

        assertThat(rows).hasSize(1)
        assertThat(rows[0].body).isEqualTo("Hi, there\nsecond line")
    }

    @Test
    fun `TC-COR-03 - a doubled quote inside a quoted field is one quote`() {
        val rows =
            CorpusCsv.parse(
                "address,body,expected_category,expected_otp\n" +
                    "BRAND,\"He said \"\"hi\"\" twice\",PERSONAL,\n",
            )

        assertThat(rows[0].body).isEqualTo("He said \"hi\" twice")
    }

    @Test
    fun `TC-COR-04 - keeps the row number so a mismatch can be found without its body`() {
        val rows =
            CorpusCsv.parse(
                """
                address,body,expected_category,expected_otp
                A,one,PERSONAL,
                B,two,PERSONAL,
                """.trimIndent(),
            )

        // Row 1 is the header, so the first data row is 2 -- the line a
        // spreadsheet shows, which is how the human finds it (CLAUDE.md keeps
        // bodies out of the report).
        assertThat(rows.map { it.number }).containsExactly(2, 3).inOrder()
    }

    @Test
    fun `TC-COR-05 - a row with an unknown category names the row, not the body`() {
        val error =
            assertThrows<IllegalArgumentException> {
                CorpusCsv.parse(
                    """
                    address,body,expected_category,expected_otp
                    A,a secret body,FRIEND,
                    """.trimIndent(),
                )
            }

        assertThat(error).hasMessageThat().contains("row 2")
        assertThat(error).hasMessageThat().doesNotContain("a secret body")
    }

    @Test
    fun `TC-COR-06 - reads a corpus from a path, as accuracyTest does`() {
        val file = Files.createTempFile("corpus", ".csv")
        file.toFile().writeText(
            "address,body,expected_category,expected_otp\n" +
                "AX-HDFCBK-T,482913 is your OTP,TRANSACTIONAL,482913\n",
        )

        val rows =
            try {
                CorpusCsv.read(file)
            } finally {
                Files.deleteIfExists(file)
            }

        assertThat(rows).hasSize(1)
        assertThat(rows[0].expectedOtp).isEqualTo("482913")
    }
}
