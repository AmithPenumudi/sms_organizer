package app.smsorganizer.core.classifier

/** The DLT template category appended to every Indian commercial header since 6 May 2025. */
enum class DltCategory { T, S, P, G }

/** What shape the sender address has (docs/05-classification.md §4). */
enum class SenderKind {
    /** `AX-HDFCBK-T` or `VM-AIRTEL`: operator prefix + registered brand. */
    DLT_HEADER,

    /** `HDFCBK`: a bare brand with no operator prefix. */
    BRAND,

    /** `56767`: a 3-6 digit short code. */
    SHORT_CODE,

    /** `+91 98765 43210`: a real phone number, so a person or a scam. */
    PHONE_NUMBER,

    /** Anything else: empty, emoji, overlong. Treated as a person, never hidden. */
    UNKNOWN,
}

data class ParsedSender(
    val raw: String,
    val kind: SenderKind,
    val operatorPrefix: String?,
    val brand: String?,
    val dltCategory: DltCategory?,
    val senderKey: String,
) {
    val isPhoneNumber: Boolean get() = kind == SenderKind.PHONE_NUMBER

    /** True for senders that are businesses rather than people. */
    val isBusiness: Boolean
        get() = kind == SenderKind.DLT_HEADER || kind == SenderKind.BRAND || kind == SenderKind.SHORT_CODE
}
