package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * RBM agent senders (ADR-0029, docs/05 §2): `example_bank_ltd_ab12cd34_agent@rbm.goog`, the sender of an RCS business
 * message that
 * Google Messages mirrors into the provider as an MMS. **The test is the host**, compared whole; the display name is
 * read from the local
 * part and fails soft. Every id here is invented, in the shape of the one observed, and none is a real agent or a real
 * number.
 */
class SenderParserRbmTest {
    private val agent = "example_bank_ltd_ab12cd34_agent@rbm.goog"

    // ---- what an agent is: the KIND, and not a DLT header borrowing a meaning ----

    @Test
    fun `an agent id is its own kind, not a DLT header, a brand or an unknown`() {
        val parsed = SenderParser.parse(agent)

        assertThat(parsed.kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(parsed.operatorPrefix).isNull()
        assertThat(parsed.brand).isNull()
        assertThat(parsed.dltCategory).isNull()
        assertThat(parsed.isBusiness).isTrue()
    }

    @Test
    fun `the host is compared whole and without regard to case, and the address may be padded`() {
        assertThat(SenderParser.parse("  $agent  ").kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(SenderParser.parse(agent.uppercase()).kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(SenderParser.parse("example_bank_ltd_ab12cd34_agent@RBM.Goog").kind).isEqualTo(SenderKind.RBM_AGENT)
    }

    /** The other direction of the host test: what only looks like it must not match. */
    @Test
    fun `an address whose host is not exactly rbm dot goog is not an agent`() {
        for (
        notAnAgent in
        listOf(
            "someone@example.com",
            "x@notrbm.goog", // a suffix match would take this
            "x@rbm.goog.evil.example", // a substring match would take this
            "x@evil.rbm.goog", // a subdomain is not the host
            "x@rbm.google",
            "@rbm.goog", // no local part
            "rbm.goog", // no @ at all
            "a@b@rbm.goog", // two @
            "x@rbm.goog@evil.example",
            "x@",
        )
        ) {
            assertThat(SenderParser.parse(notAnAgent).kind).isNotEqualTo(SenderKind.RBM_AGENT)
        }
    }

    /** Only reached where nothing else took the address: no address that parsed before this kind existed can change. */
    @Test
    fun `nothing that parsed before the agent kind existed parses differently`() {
        val before =
            mapOf(
                "AX-HDFCBK-T" to SenderKind.DLT_HEADER,
                "VM-AIRTEL" to SenderKind.DLT_HEADER,
                "HDFCBK" to SenderKind.BRAND,
                "56767" to SenderKind.SHORT_CODE,
                "+919876543210" to SenderKind.PHONE_NUMBER,
                "09876543210" to SenderKind.PHONE_NUMBER,
                "" to SenderKind.UNKNOWN,
                "someone@example.com" to SenderKind.UNKNOWN,
                "x@notrbm.goog" to SenderKind.UNKNOWN,
                "a-very-long-alphanumeric-sender-id" to SenderKind.UNKNOWN,
            )

        for ((address, kind) in before) assertThat(SenderParser.parse(address).kind).isEqualTo(kind)
        for (row in GoldenCorpus.load().filterNot { it.address.contains("@rbm.goog", ignoreCase = true) }) {
            assertThat(SenderParser.parse(row.address).kind).isNotEqualTo(SenderKind.RBM_AGENT)
        }
    }

    // ---- the key: unchanged, so nothing already stored moves ----

    /**
     * The key is the whole normalised address, as it was while an agent id was UNKNOWN: an override or a block
     * made then still applies.
     */
    @Test
    fun `the sender key and the block key are the whole address, as they were before the kind existed`() {
        assertThat(SenderParser.parse(agent).senderKey).isEqualTo("EXAMPLE_BANK_LTD_AB12CD34_AGENT@RBM.GOOG")
        assertThat(SenderParser.blockKey(agent))
            .isEqualTo(SenderBlockKey(SenderBlockKind.OTHER, "EXAMPLE_BANK_LTD_AB12CD34_AGENT@RBM.GOOG"))
    }

    @Test
    fun `an agent is never blocked as a brand, so it cannot be mistaken for a DLT brand of the same letters`() {
        assertThat(SenderParser.blockKey(agent).kind).isNotEqualTo(SenderBlockKind.BRAND)
    }

    // ---- the display name: from the local part, and it fails soft ----

    @Test
    fun `the generated id and the word agent are dropped, underscores become spaces and words are capitalised`() {
        assertThat(SenderParser.parse(agent).displayName).isEqualTo("Example Bank Ltd")
        assertThat(SenderParser.parse("example_shop_ab12cd34_agent@rbm.goog").displayName).isEqualTo("Example Shop")
    }

    /** One observed id is enough for the host and not for the suffix: with no id-shaped token nothing is dropped. */
    @Test
    fun `a local part without the id-shaped suffix is shown in full`() {
        assertThat(
            SenderParser.parse("example_bank_ltd_agent@rbm.goog").displayName,
        ).isEqualTo("Example Bank Ltd Agent")
        assertThat(SenderParser.parse("example_bank@rbm.goog").displayName).isEqualTo("Example Bank")
    }

    /** The strip must not eat a real word: a token of letters only is a word, not a generated id. */
    @Test
    fun `a trailing real word before agent is not mistaken for the generated id`() {
        assertThat(
            SenderParser.parse("example_foodstuffs_agent@rbm.goog").displayName,
        ).isEqualTo("Example Foodstuffs Agent")
    }

    /** The boundary of the digit rule: one digit is enough to be an id token, and six characters is enough. */
    @Test
    fun `an id token with exactly one digit, or exactly six characters, is dropped`() {
        assertThat(SenderParser.parse("example_bank_abcdef1_agent@rbm.goog").displayName).isEqualTo("Example Bank")
        assertThat(SenderParser.parse("example_bank_abcde1_agent@rbm.goog").displayName).isEqualTo("Example Bank")
    }

    @Test
    fun `an id token shorter than six characters is not dropped`() {
        assertThat(
            SenderParser.parse("example_bank_ab1c2_agent@rbm.goog").displayName,
        ).isEqualTo("Example Bank Ab1c2 Agent")
    }

    /** The strip must leave something: if dropping the suffix would leave nothing, nothing is dropped. */
    @Test
    fun `a name that would be left empty by the strip keeps the whole local part`() {
        assertThat(SenderParser.parse("_ab12cd34_agent@rbm.goog").displayName).isEqualTo("Ab12cd34 Agent")
    }

    /** Never blank: a local part with no word in it has no name, and the caller then shows the address. */
    @Test
    fun `a local part with no word in it has no display name rather than a blank one`() {
        assertThat(SenderParser.parse("_@rbm.goog").displayName).isNull()
        assertThat(SenderParser.parse("__@rbm.goog").displayName).isNull()
    }

    @Test
    fun `no other kind has a display name`() {
        for (address in listOf("AX-HDFCBK-T", "HDFCBK", "56767", "+919876543210", "someone@example.com", "")) {
            assertThat(SenderParser.parse(address).displayName).isNull()
        }
    }
}
