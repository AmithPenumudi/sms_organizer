package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message

/**
 * The radio, as everything above it needs to see it
 * (`03-code-structure.md` §3.1).
 *
 * One method, and it takes the stored row rather than the four loose values
 * §3.1 sketched (`smsId`, `address`, `body`, `subId`). Those four always come
 * from the same place -- the row [MessageRepository.insertOutgoing] just
 * returned -- and splitting them up invites the one mistake that matters here:
 * an id from one message with the body of another, which would write a delivery
 * report onto somebody else's bubble.
 *
 * Not a `suspend` function. Handing a message to `SmsManager` is a binder call
 * that returns at once; the work happens on the network and comes back as a
 * broadcast, not as a return value. Marking it `suspend` would suggest the
 * caller can await the send, which nothing can.
 */
interface SmsGateway {
    /**
     * Hands [message] to the platform, divided into as many parts as its text
     * needs.
     *
     * Throws whatever the platform throws -- no SMS role, no telephony, a body
     * it will not accept. The caller owns what that means for the row.
     */
    fun send(message: Message)
}
