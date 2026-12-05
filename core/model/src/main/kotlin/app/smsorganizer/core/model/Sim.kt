package app.smsorganizer.core.model

/**
 * One SIM the phone can send on, as `SubscriptionManager` describes it
 * (`02-architecture.md` §3.3).
 *
 * What is deliberately *not* here is the SIM's own phone number.
 * `SubscriptionInfo` offers it, nothing in this app needs it, and it is the one
 * field of a subscription that identifies the user (CLAUDE.md: never log a full
 * phone number). The name, the slot and the colour are what a picker has to
 * show.
 *
 * @param subscriptionId the id `SmsManager.createForSubscriptionId` takes and
 *   the provider stores in `sub_id`. It is not the slot: it is minted per SIM
 *   and keeps counting up as SIMs are swapped, so slot 0 is rarely
 *   subscription 0.
 * @param displayName the carrier or user-given name, which may be blank. A
 *   blank one is left blank rather than filled in here: the words to fall back
 *   to ("SIM 1") are UI text and belong in a string resource, and this module is
 *   pure Kotlin (docs/03 §1).
 * @param slotIndex which physical slot it is in, counted from 0. What the user
 *   sees as "SIM 1" is slot 0.
 * @param colour the tint the system uses for this SIM, as a packed ARGB int, or
 *   null when the platform offered none. The same colour the system's own SIM
 *   picker uses, so the two agree.
 */
data class Sim(
    val subscriptionId: Int,
    val displayName: String,
    val slotIndex: Int,
    val colour: Int? = null,
)
