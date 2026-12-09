package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Who a blocked sender *is* (FR-M12, step 1.6d), which is the whole of
 * TC-BLK-02 and TC-BLK-03 reduced to one pure function: `SenderParser.blockKey`.
 *
 * Next to `SenderParserTest` and not beside the use cases, because this is the
 * same question TC-SP-08 and TC-SP-09 already ask about overrides -- when are
 * two addresses one sender -- with one answer, not two. The block adds the kind,
 * and the kind is what TC-BLK-03 turns on.
 */
class SenderBlockKeyTest {
    /** TC-BLK-02: two operator routes to one brand are one sender. */
    @Test
    fun `every operator route to a brand has the same key`() {
        val keys =
            listOf("AX-HDFCBK-T", "VM-HDFCBK-T", "JK-HDFCBK-S", "VM-HDFCBK", "  ax-hdfcbk-t  ")
                .map(SenderParser::blockKey)
                .distinct()

        assertThat(keys).containsExactly(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"))
    }

    /** A brand on its own is the same brand: `HDFCBK` is who sent `AX-HDFCBK-T`. */
    @Test
    fun `a bare brand and a header carrying it are one sender`() {
        assertThat(SenderParser.blockKey("HDFCBK")).isEqualTo(SenderParser.blockKey("AX-HDFCBK-T"))
    }

    /** TC-SP-09's rule, now deciding a block: one number, however it was written. */
    @Test
    fun `a number keys on its last ten digits`() {
        val keys =
            listOf("+919876543210", "09876543210", "+91 98765 43210", "98765-43210")
                .map(SenderParser::blockKey)
                .distinct()

        assertThat(keys).containsExactly(SenderBlockKey(SenderBlockKind.NUMBER, "9876543210"))
    }

    /**
     * TC-BLK-03. `987654` is a legal registered brand -- the DLT pattern allows
     * digits -- and reads like part of the blocked number, which is exactly the
     * trap: equality of the whole key is the test, never containment.
     */
    @Test
    fun `a number and a DLT brand made of the same digits are different senders`() {
        val number = SenderParser.blockKey("+919876543210")
        val brand = SenderParser.blockKey("AD-987654-P")

        assertThat(brand).isNotEqualTo(number)
        assertThat(brand.value).isNotEqualTo(number.value)
    }

    /**
     * The case the kind is for: a short code and a registered brand can spell
     * the same thing, and blocking the one must not silence the other. Without
     * the kind these two keys would be equal.
     */
    @Test
    fun `a short code and a brand that spell the same thing are different senders`() {
        val shortCode = SenderParser.blockKey("56767")
        val brand = SenderParser.blockKey("AX-56767-T")

        assertThat(shortCode).isEqualTo(SenderBlockKey(SenderBlockKind.NUMBER, "56767"))
        assertThat(brand).isEqualTo(SenderBlockKey(SenderBlockKind.BRAND, "56767"))
        assertThat(shortCode).isNotEqualTo(brand)
    }

    /**
     * An address the parser cannot read is blocked exactly as it arrived, and
     * matches nothing else. Hiding a sender nobody can parse is still something
     * the user may want; guessing who they are is not (TC-SP-10).
     */
    @Test
    fun `an address of no recognisable shape is its own sender`() {
        for (address in listOf("", "   ", "😀🚀", "!!!", "-")) {
            val key = SenderParser.blockKey(address)

            assertThat(key.kind).isEqualTo(SenderBlockKind.OTHER)
            assertThat(key.value).isEqualTo(address.trim().uppercase())
        }
    }

    /** The same key a category override is stored against (docs/04 §3). */
    @Test
    fun `the key is the senderKey the rest of the app already uses`() {
        for (address in listOf("AX-HDFCBK-T", "+919876543210", "56767", "HDFCBK", "!!!")) {
            assertThat(SenderParser.blockKey(address).value)
                .isEqualTo(SenderParser.parse(address).senderKey)
        }
    }
}
