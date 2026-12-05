package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.SmsGateway
import app.smsorganizer.core.model.Message

class FakeSmsGateway : SmsGateway {
    /** Every message handed to [send], in order. */
    val sent = mutableListOf<Message>()

    /**
     * Set it to make the platform refuse the send, as a revoked SMS role
     * (`SecurityException`) or a tablet with no telephony
     * (`UnsupportedOperationException`) would.
     */
    var failure: Throwable? = null

    override fun send(message: Message) {
        failure?.let { throw it }
        sent += message
    }
}
