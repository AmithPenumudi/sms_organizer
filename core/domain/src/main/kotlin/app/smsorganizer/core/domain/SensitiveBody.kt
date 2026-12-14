package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.OtpExtractor
import app.smsorganizer.core.classifier.StandaloneCode

/**
 * Whether a message body holds a one-time code, and so must not be left on the
 * clipboard for anything that reads it to show (TC-FWD-02, step 1.7a).
 *
 * It is `OtpExtractor` and nothing else. What counts as an OTP is settled in
 * `05-classification.md` §5 and tested by TC-OTP-01..10, and a second notion of
 * it here -- "does the body contain four digits", say -- would disagree with the
 * first on exactly the messages that matter: an amount, a year and a masked
 * account number are the three things that extractor spends most of its rules
 * refusing. The answer a clipboard needs is narrower than the one the classifier
 * needs, so what crosses is a `Boolean` and not the code: nothing above this has
 * any business holding the digits.
 *
 * A plain function rather than a class, for the reason `formatConversationTimestamp`
 * is one in `core:designsystem`: it reads nothing, has no collaborator to swap
 * and nothing to construct. It lives in `core:domain` because that is the one
 * module a feature may see which may in turn see `core:classifier` (docs/03 §1),
 * and `OtpExtractor` is `implementation` there, so the type does not escape --
 * only the verdict does.
 *
 * Used again in 2.3 by the OTP chip's own copy button (TC-OTPUI-01), which is
 * the same question asked about the same body.
 */
fun holdsOneTimeCode(body: String): Boolean = OtpExtractor.extract(body) != null

/** Whether [body] is **only** a code: no amount, masked account or transaction word (ADR-0021). */
fun isOnlyAOneTimeCode(body: String): Boolean = StandaloneCode.isOnlyACode(body)

/** Whether [body] is also a record of something: an amount, a masked account or a transaction word. */
fun holdsARecord(body: String): Boolean = StandaloneCode.holdsARecord(body)
