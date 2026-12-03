package app.smsorganizer.core.classifier

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Test IDs TC-SP-01..10 from docs/07-testing.md §3.1, covering FR-S3 and FR-S5.
 */
class SenderParserTest {
    @Test
    fun `TC-SP-01 - full DLT header splits into operator prefix, brand and category`() {
        val parsed = SenderParser.parse("AX-HDFCBK-T")

        assertThat(parsed.kind).isEqualTo(SenderKind.DLT_HEADER)
        assertThat(parsed.operatorPrefix).isEqualTo("AX")
        assertThat(parsed.brand).isEqualTo("HDFCBK")
        assertThat(parsed.dltCategory).isEqualTo(DltCategory.T)
    }

    @Test
    fun `TC-SP-02 - lower case header with surrounding spaces is still parsed`() {
        val parsed = SenderParser.parse("  vm-airtel-s  ")

        assertThat(parsed.kind).isEqualTo(SenderKind.DLT_HEADER)
        assertThat(parsed.operatorPrefix).isEqualTo("VM")
        assertThat(parsed.brand).isEqualTo("AIRTEL")
        assertThat(parsed.dltCategory).isEqualTo(DltCategory.S)
    }

    @Test
    fun `TC-SP-03 - government header is category G`() {
        assertThat(SenderParser.parse("JD-GOVTIN-G").dltCategory).isEqualTo(DltCategory.G)
    }

    @Test
    fun `TC-SP-04 - header without a suffix parses the brand and leaves category null`() {
        val parsed = SenderParser.parse("VM-AIRTEL")

        assertThat(parsed.kind).isEqualTo(SenderKind.DLT_HEADER)
        assertThat(parsed.brand).isEqualTo("AIRTEL")
        assertThat(parsed.dltCategory).isNull()
    }

    @Test
    fun `TC-SP-05 - bare brand has no operator prefix`() {
        val parsed = SenderParser.parse("HDFCBK")

        assertThat(parsed.kind).isEqualTo(SenderKind.BRAND)
        assertThat(parsed.brand).isEqualTo("HDFCBK")
        assertThat(parsed.operatorPrefix).isNull()
    }

    @Test
    fun `TC-SP-06 - a phone number is not a header`() {
        val parsed = SenderParser.parse("+91 98765 43210")

        assertThat(parsed.kind).isEqualTo(SenderKind.PHONE_NUMBER)
        assertThat(parsed.isPhoneNumber).isTrue()
        assertThat(parsed.isBusiness).isFalse()
        assertThat(parsed.brand).isNull()
    }

    @Test
    fun `TC-SP-07 - a five digit sender is a short code`() {
        val parsed = SenderParser.parse("56767")

        assertThat(parsed.kind).isEqualTo(SenderKind.SHORT_CODE)
        assertThat(parsed.isBusiness).isTrue()
        assertThat(parsed.isPhoneNumber).isFalse()
    }

    @Test
    fun `TC-SP-08 - two headers for the same brand share a sender key`() {
        // So that one "Move to..." covers every operator and template category
        // the brand sends through (FR-S5).
        val viaAx = SenderParser.parse("AX-HDFCBK-T")
        val viaJk = SenderParser.parse("JK-HDFCBK-S")

        assertThat(viaAx.senderKey).isEqualTo(viaJk.senderKey)
        assertThat(viaAx.senderKey).isEqualTo("HDFCBK")
    }

    @Test
    fun `TC-SP-09 - the same number written two ways shares a sender key`() {
        val international = SenderParser.parse("+919876543210")
        val national = SenderParser.parse("09876543210")

        assertThat(international.senderKey).isEqualTo(national.senderKey)
        assertThat(international.senderKey).isEqualTo("9876543210")
    }

    @Test
    fun `TC-SP-11 - raw keeps the address exactly as the provider gave it`() {
        // Parsing normalises case and spacing to decide the category, but anything
        // shown to the user or written to a debug log must be the real address.
        val addresses = listOf("  vm-airtel-s  ", "AX-HDFCBK-T", "+91 98765 43210", "56767", "")

        for (address in addresses) {
            assertThat(SenderParser.parse(address).raw).isEqualTo(address)
        }
    }

    @Test
    fun `TC-SP-10 - junk addresses parse to UNKNOWN instead of crashing`() {
        val junk = listOf("", "   ", "😀🚀", "A".repeat(200), "!!!", "-")

        for (address in junk) {
            val parsed = SenderParser.parse(address)

            assertThat(parsed.kind).isEqualTo(SenderKind.UNKNOWN)
            assertThat(parsed.isBusiness).isFalse()
            assertThat(parsed.isPhoneNumber).isFalse()
        }
    }

    @Test
    fun `TC-SP-12 - a header whose brand is shorter than six characters still parses`() {
        // DLT headers are allocated as up to six characters, not exactly six:
        // TM-BSNL and AD-IDEA are real. Requiring six dropped them to UNKNOWN,
        // which lost the suffix and filed commercial messages as Personal.
        val parsed = SenderParser.parse("AD-IDEA-P")

        assertThat(parsed.kind).isEqualTo(SenderKind.DLT_HEADER)
        assertThat(parsed.brand).isEqualTo("IDEA")
        assertThat(parsed.dltCategory).isEqualTo(DltCategory.P)
    }
}
