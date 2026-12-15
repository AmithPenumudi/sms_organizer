package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind

/**
 * Turns a raw SMS sender address into the shape the classifier reasons about, and
 * into the stable `senderKey` that user overrides are stored against.
 *
 * The patterns come from docs/05-classification.md §4. Since 6 May 2025 every
 * Indian commercial header carries a DLT template category suffix, which is the
 * single strongest categorisation signal available (FR-S3).
 *
 * This is a pure function with no I/O and no Android types, and it never throws:
 * an address it does not recognise becomes [SenderKind.UNKNOWN], which the
 * classifier treats as a person. Hiding a message is worse than mis-tabbing one.
 */
object SenderParser {
    private const val SENDER_KEY_PHONE_DIGITS = 10

    /** `AX-HDFCBK-T`: operator prefix, registered brand of up to 6 characters, DLT category. */
    private val FULL_HEADER = Regex("""^([A-Z]{2})-([A-Z0-9]{2,6})-([TSPG])$""")

    /** `VM-AIRTEL`: older or roaming traffic, which arrives without the suffix. */
    private val HEADER_WITHOUT_CATEGORY = Regex("""^([A-Z]{2})-([A-Z0-9]{2,6})$""")

    /** `HDFCBK`: a brand on its own. Must hold at least one letter, or it is digits. */
    private val BARE_BRAND = Regex("""^[A-Z0-9]{3,9}$""")

    /** `56767`: short codes are 3 to 6 digits; anything longer is a real number. */
    private val SHORT_CODE = Regex("""^[0-9]{3,6}$""")

    /** `+91 98765 43210`, `09876543210`. */
    private val PHONE_NUMBER = Regex("""^\+?[0-9][0-9 \-]{6,}$""")

    /**
     * Tried in order; the first shape that matches wins. The order matters in one
     * place: a 3-6 digit address is a short code, and only a longer run of digits
     * is a real phone number.
     */
    fun parse(address: String): ParsedSender {
        val normalised = address.trim().uppercase()
        return fullHeader(address, normalised)
            ?: headerWithoutCategory(address, normalised)
            ?: shortCode(address, normalised)
            ?: phoneNumber(address, normalised)
            ?: bareBrand(address, normalised)
            ?: RbmAgent.parse(address, normalised)
            ?: unknown(address, normalised)
    }

    /**
     * Who to block when the user blocks [address] (FR-M12, step 1.6d).
     *
     * The same [ParsedSender.senderKey] a category override is stored against,
     * plus the kind of thing it is. Both halves are the requirement:
     *
     * - **The key, not the header.** `AX-HDFCBK-T` and `VM-HDFCBK-T` are one
     *   brand reached by two operator routes, so [parse] has already reduced
     *   both to `HDFCBK` -- and a number to its last ten digits, so
     *   `+919876543210` and `09876543210` are one sender (TC-SP-08, TC-SP-09).
     * - **The kind, not only the key.** A registered brand may be digits, so a
     *   short code and a brand can spell the same thing and still be two
     *   senders. Blocking a number must not silence a brand that happens to
     *   contain those digits (TC-BLK-03), and the kind is what makes that a
     *   comparison of two fields rather than of two strings.
     *
     * Never a substring of anything: two senders are the same sender when their
     * keys are *equal* and their kinds agree, and never because one reads like
     * part of the other.
     */
    fun blockKey(address: String): SenderBlockKey {
        val parsed = parse(address)
        // Five shapes onto three. A short code and a phone number are both
        // numbers as far as a block is concerned -- what the user blocked is
        // digits, and the key already holds whichever digits identify the
        // sender -- and a header and a bare brand are both a brand.
        val kind =
            when (parsed.kind) {
                SenderKind.DLT_HEADER, SenderKind.BRAND -> SenderBlockKind.BRAND

                SenderKind.SHORT_CODE, SenderKind.PHONE_NUMBER -> SenderBlockKind.NUMBER

                // The key is the full address, exactly as it was while an agent id was UNKNOWN, so no override or block
                // already stored
                // against one moves. Never BRAND: that kind's meaning is a DLT brand across operator routes.
                SenderKind.UNKNOWN, SenderKind.RBM_AGENT -> SenderBlockKind.OTHER
            }
        return SenderBlockKey(kind = kind, value = parsed.senderKey)
    }

    private fun fullHeader(
        address: String,
        normalised: String,
    ): ParsedSender? =
        FULL_HEADER.matchEntire(normalised)?.let { match ->
            val (prefix, brand, category) = match.destructured
            header(address, prefix, brand, DltCategory.valueOf(category))
        }

    private fun headerWithoutCategory(
        address: String,
        normalised: String,
    ): ParsedSender? =
        HEADER_WITHOUT_CATEGORY.matchEntire(normalised)?.let { match ->
            val (prefix, brand) = match.destructured
            header(address, prefix, brand, dltCategory = null)
        }

    private fun shortCode(
        address: String,
        normalised: String,
    ): ParsedSender? =
        if (SHORT_CODE.matches(normalised)) {
            ParsedSender(
                raw = address,
                kind = SenderKind.SHORT_CODE,
                operatorPrefix = null,
                brand = null,
                dltCategory = null,
                senderKey = normalised,
            )
        } else {
            null
        }

    private fun phoneNumber(
        address: String,
        normalised: String,
    ): ParsedSender? =
        if (PHONE_NUMBER.matches(normalised)) {
            ParsedSender(
                raw = address,
                kind = SenderKind.PHONE_NUMBER,
                operatorPrefix = null,
                brand = null,
                dltCategory = null,
                senderKey = phoneSenderKey(normalised),
            )
        } else {
            null
        }

    private fun bareBrand(
        address: String,
        normalised: String,
    ): ParsedSender? =
        if (BARE_BRAND.matches(normalised) && normalised.any { it.isLetter() }) {
            ParsedSender(
                raw = address,
                kind = SenderKind.BRAND,
                operatorPrefix = null,
                brand = normalised,
                dltCategory = null,
                senderKey = normalised,
            )
        } else {
            null
        }

    private fun unknown(
        address: String,
        normalised: String,
    ) = ParsedSender(
        raw = address,
        kind = SenderKind.UNKNOWN,
        operatorPrefix = null,
        brand = null,
        dltCategory = null,
        senderKey = normalised,
    )

    private fun header(
        address: String,
        prefix: String,
        brand: String,
        dltCategory: DltCategory?,
    ) = ParsedSender(
        raw = address,
        kind = SenderKind.DLT_HEADER,
        operatorPrefix = prefix,
        brand = brand,
        dltCategory = dltCategory,
        // The brand alone is the key, so AX-HDFCBK-T and JK-HDFCBK-S share one
        // override: the user moved "HDFCBK", not one operator's route to it.
        senderKey = brand,
    )

    /**
     * The last ten digits, so `+919876543210` and `09876543210` are one sender.
     * Ten because that is the length of an Indian mobile number; shorter numbers
     * keep whatever digits they have.
     */
    private fun phoneSenderKey(normalised: String): String =
        normalised.filter { it.isDigit() }.takeLast(SENDER_KEY_PHONE_DIGITS)
}
