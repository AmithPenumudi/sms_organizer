package app.smsorganizer.core.classifier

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
            ?: unknown(address, normalised)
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
