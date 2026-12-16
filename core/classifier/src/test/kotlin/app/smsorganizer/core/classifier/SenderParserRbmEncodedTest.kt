package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The second form of an RBM agent's address (ADR-0030): the thread's canonical address holds the **unpadded, lower-case
 * base32 of the
 * plain `...@rbm.goog` text**, while the message's own `addr` row holds the plain one. Both must be **one sender** (one
 * key), and
 * recognising the encoded form must add no rule of its own: it is decoded, and the decoded text goes through the same
 * whole-host test.
 *
 * Every literal below is the base32 of an **invented** address, produced independently of the code under test (Python's
 * `base64.b32encode`, lower-cased, padding stripped), never the encoder in `Base32Text`. None is a real agent.
 */
class SenderParserRbmEncodedTest {
    private val plainBank = "example_bank_ltd_ab12cd34_agent@rbm.goog"
    private val encodedBank = "mv4gc3lqnrsv6ytbnzvv63dumrpwcyrrgjrwimzul5qwozlooraheytnfztw633h"
    private val plainShop = "example_shop_cd34ef56_agent@rbm.goog"
    private val encodedShop = "mv4gc3lqnrsv643in5yf6y3egm2gkzrvgzpwcz3fnz2ea4tcnuxgo33pm4"

    // ---- what it is: the same agent, by the same host test ----

    @Test
    fun `the encoded form of an agent is that agent, with the same name and a raw that stays as it arrived`() {
        val parsed = SenderParser.parse(encodedBank)

        assertThat(parsed.kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(parsed.displayName).isEqualTo("Example Bank Ltd")
        assertThat(parsed.raw).isEqualTo(encodedBank)
        assertThat(parsed.operatorPrefix).isNull()
        assertThat(parsed.brand).isNull()
        assertThat(parsed.dltCategory).isNull()
        assertThat(parsed.isBusiness).isTrue()
    }

    /** The observed form is lower case; an upper-case copy and a padded-with-spaces copy are the same address. */
    @Test
    fun `upper case and lower case both decode, and the address may be padded with spaces`() {
        assertThat(SenderParser.parse(encodedBank).kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(SenderParser.parse(encodedBank.uppercase()).kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(SenderParser.parse("  $encodedBank  ").kind).isEqualTo(SenderKind.RBM_AGENT)
        assertThat(SenderParser.parse(encodedBank.uppercase()).displayName).isEqualTo("Example Bank Ltd")
    }

    // ---- THE KEY: one agent is one sender, however its address arrived ----

    /**
     * Both directions. Equal for one agent in its two forms (a block or move made from the inbox row, which holds the
     * encoded
     * form, must be the key the label and notification paths, which hold the plain one, look up); **unequal** for two
     * different
     * agents, so "one key" is not "every agent is one key".
     */
    @Test
    fun `plain and encoded forms of one agent have the same sender key and block key, and two agents do not`() {
        assertThat(SenderParser.parse(encodedBank).senderKey).isEqualTo(SenderParser.parse(plainBank).senderKey)
        assertThat(SenderParser.blockKey(encodedBank)).isEqualTo(SenderParser.blockKey(plainBank))
        assertThat(SenderParser.blockKey(encodedBank))
            .isEqualTo(SenderBlockKey(SenderBlockKind.OTHER, "EXAMPLE_BANK_LTD_AB12CD34_AGENT@RBM.GOOG"))

        assertThat(SenderParser.blockKey(encodedShop)).isEqualTo(SenderParser.blockKey(plainShop))
        assertThat(SenderParser.blockKey(encodedBank)).isNotEqualTo(SenderParser.blockKey(plainShop))
        assertThat(SenderParser.blockKey(encodedBank)).isNotEqualTo(SenderParser.blockKey(encodedShop))
        assertThat(SenderParser.blockKey(plainBank)).isNotEqualTo(SenderParser.blockKey(encodedShop))
    }

    // ---- the host test still does all the discriminating ----

    /**
     * What decodes to an address, but not an agent's: a suffix, a substring, a subdomain, two `@`, no local part,
     * another host.
     */
    @Test
    fun `an encoded address whose host is not exactly rbm dot goog is not an agent`() {
        val notAgents =
            mapOf(
                "x@rbm.goog.evil.example" to "pbaheytnfztw633hfzsxm2lmfzsxqylnobwgk", // a substring match takes it
                "x@notrbm.goog" to "pbag433uojrg2lthn5xwo", // a suffix match takes it
                "x@evil.rbm.goog" to "pbagk5tjnqxheytnfztw633h", // a subdomain
                "a@b@rbm.goog" to "mfageqdsmjws4z3pn5tq", // two @
                "@rbm.goog" to "ibzge3jom5xw6zy", // no local part
                "x@example.com" to "pbagk6dbnvygyzjomnxw2",
                "rbm.goog" to "ojrg2lthn5xwo", // no @ at all
            )
        for ((_, encoded) in notAgents) {
            assertThat(SenderParser.parse(encoded).kind).isEqualTo(SenderKind.UNKNOWN)
        }
    }

    /** The realistic near-miss: valid base32 that decodes to valid UTF-8 which is simply not an address. */
    @Test
    fun `valid base32 of ordinary text is not an agent`() {
        for (
        encoded in
        listOf(
            "nj2xg5baonxw2zjao5xxezdteb2gqyluebqxezjanzxxiidbnyqgczdeojsxg4zamf2caylmnq",
            "nbswy3dpeb3w64tmmqwca5dinfzsa2ltebqsa3tpojwwc3baonsw45dfnzrwk",
        )
        ) {
            assertThat(SenderParser.parse(encoded).kind).isEqualTo(SenderKind.UNKNOWN)
        }
    }

    // ---- decoding is total, and canonical or nothing ----

    /** Not what the encoder produces for any text: each is "not an agent" and the raw address is shown, as today. */
    @Test
    fun `an encoding that is not canonical is not decoded`() {
        // The last character carries two bits that must be zero; the same bytes with a stray bit set are another
        // string.
        assertThat(SenderParser.parse(encodedShop.dropLast(1) + "5").kind).isEqualTo(SenderKind.UNKNOWN)
        // A length no whole number of bytes produces (57 of the 58 characters).
        assertThat(SenderParser.parse(encodedShop.dropLast(1)).kind).isEqualTo(SenderKind.UNKNOWN)
        // A truncation to a valid length decodes to text with a different host.
        assertThat(SenderParser.parse(encodedShop.dropLast(2)).kind).isEqualTo(SenderKind.UNKNOWN)
        // Padding is not part of the observed form and is refused, not stripped.
        assertThat(SenderParser.parse("mfaheytnfztw633h====").kind).isEqualTo(SenderKind.UNKNOWN)
        assertThat(SenderParser.parse(encodedBank + "=").kind).isEqualTo(SenderKind.UNKNOWN)
        // A character outside the alphabet, and one inside it that is a digit base32 does not have.
        assertThat(SenderParser.parse(encodedBank.replaceFirst('v', '1')).kind).isEqualTo(SenderKind.UNKNOWN)
        assertThat(SenderParser.parse(encodedBank.replaceFirst('v', '-')).kind).isEqualTo(SenderKind.UNKNOWN)
    }

    /**
     * Bytes that are not UTF-8 are refused, not repaired: a lenient decode would turn `x\xff@rbm.goog` into an agent.
     */
    @Test
    fun `bytes that are not UTF-8 are not an agent`() {
        assertThat(SenderParser.parse("pd7ua4tcnuxgo33pm4").kind).isEqualTo(SenderKind.UNKNOWN) // x, 0xFF, @rbm.goog
        assertThat(SenderParser.parse("ymuea4tcnuxgo33pm4").kind).isEqualTo(SenderKind.UNKNOWN) // 0xC3 0x28, @rbm.goog
    }

    /** Totality: nothing a provider could hand over makes the parser throw or call an address an agent by accident. */
    @Test
    fun `no string makes the decoder throw, and random strings are never agents`() {
        val odd =
            listOf(
                "",
                " ",
                "a",
                "=",
                "====",
                "mzxw6===",
                "a".repeat(200),
                "ñ",
                "😀😀😀😀😀😀😀😀",
                "\u0000",
                "2".repeat(16),
                "7".repeat(57),
            )
        for (address in odd) assertThat(SenderParser.parse(address).kind).isNotEqualTo(SenderKind.RBM_AGENT)

        val random = Random(20261215)
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567=-+ 018"
        repeat(2_000) {
            val address = String(CharArray(random.nextInt(0, 90)) { alphabet[random.nextInt(alphabet.length)] })
            assertThat(SenderParser.parse(address).kind).isNotEqualTo(SenderKind.RBM_AGENT)
        }
    }

    /**
     * The RFC 4648 test vectors (lower case, unpadded) through the decoder, so it is a base32 decoder and not an agent
     * matcher.
     */
    @Test
    fun `the decoder reads the RFC 4648 test vectors`() {
        val vectors =
            mapOf(
                "my" to "f",
                "mzxq" to "fo",
                "mzxw6" to "foo",
                "mzxw6yq" to "foob",
                "mzxw6ytb" to "fooba",
                "mzxw6ytboi" to "foobar",
            )
        for ((encoded, text) in vectors) assertThat(Base32Text.decode(encoded)).isEqualTo(text)
        assertThat(Base32Text.decode("")).isNull()
    }

    // ---- nothing that parsed before changes ----

    @Test
    fun `no earlier shape and no corpus address is read as an encoded agent`() {
        val before =
            listOf(
                "AX-HDFCBK-T",
                "VM-AIRTEL",
                "HDFCBK",
                "56767",
                "+919876543210",
                "09876543210",
                "someone@example.com",
                "x@notrbm.goog",
            )
        for (address in before) assertThat(SenderParser.parse(address).kind).isNotEqualTo(SenderKind.RBM_AGENT)
        for (row in GoldenCorpus.load().filterNot { it.address.contains("@rbm.goog", ignoreCase = true) }) {
            assertThat(SenderParser.parse(row.address).kind).isNotEqualTo(SenderKind.RBM_AGENT)
        }
    }
}
