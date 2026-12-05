package app.smsorganizer.core.telephony

/**
 * A message another app has asked this one to write (FR-M8, FR-M9): who to, and
 * what, either of which may be missing.
 *
 * Not [app.smsorganizer.core.model.OutgoingSms], which is a message on its way
 * to the provider and the radio. This one has not been through `SendMessage`'s
 * validation, has no SIM and no timestamp, and in the `SENDTO` case is not
 * meant to be sent at all until the user has read it and pressed send.
 */
data class ComposeRequest(
    val address: String,
    val body: String,
)
