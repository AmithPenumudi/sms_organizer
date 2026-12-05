package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Sim

/**
 * The SIMs the phone can send on (`02-architecture.md` §3.3, docs/03 §3.1).
 *
 * **Read on demand, not observed.** Every other repository here exposes a
 * `Flow`, because the thing it reads changes while a screen is open: messages
 * arrive, contacts are renamed, the SMS role is taken away. A SIM is not like
 * that -- changing one means opening the tray, which cycles the modem and in
 * practice takes the user out of the app -- so the conversation screen reads the
 * list when it opens and `SubscriptionManager`'s change listener, with the
 * API-level split in how it is registered, is not worth carrying for it. If a
 * later step needs a swap noticed live, this grows a `Flow` beside the read
 * rather than instead of it.
 */
interface SimRepository {
    /**
     * Every SIM that is in the phone and switched on, in slot order, or an empty
     * list.
     *
     * Empty is a normal answer and never an error: a phone with no telephony
     * hardware at all, and a phone whose user has refused `READ_PHONE_STATE`,
     * both report none. The caller's job is to carry on sending on the
     * platform's default SIM ([app.smsorganizer.core.model.Message.UNKNOWN_SUBSCRIPTION])
     * and to offer no choice, which is also the right behaviour on the
     * single-SIM phone most users have.
     */
    suspend fun activeSims(): List<Sim>
}
