package app.smsorganizer.core.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.model.Sim
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * [SimRepository] over `SubscriptionManager` (`02-architecture.md` §3.3).
 *
 * The only class in the app that touches `SubscriptionInfo`, and it maps away
 * from it immediately: the platform type carries the SIM's own phone number and
 * its ICCID, neither of which anything here needs and both of which are exactly
 * what must not spread (CLAUDE.md, NFR-1). [Sim] holds the name, the slot and
 * the colour.
 *
 * **Every failure is an empty list.** Reading subscriptions needs
 * `READ_PHONE_STATE`, which sits outside the SMS permission group, so the role
 * does not grant it and the user can refuse or revoke it on its own -- and a
 * phone with no telephony hardware has no manager to ask at all. None of that
 * is an error worth propagating: the honest answer is "no SIM to choose
 * between", which is also a single-SIM phone's answer, and the send path
 * already knows what to do with it.
 *
 * @param dispatcher the IO dispatcher. `getActiveSubscriptionInfoList` is a
 *   binder call into the phone process, so it is not for the main thread.
 */
class PlatformSimRepository(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher,
) : SimRepository {
    override suspend fun activeSims(): List<Sim> =
        withContext(dispatcher) {
            subscriptions()
                // Slot order, because the picker names a SIM by its slot and the
                // platform returns them in whatever order it holds them. A user
                // who replaced the SIM in slot 1 has the higher subscription id
                // on the lower slot, which is when the two orders disagree.
                .sortedBy { it.simSlotIndex }
                .map { it.toSim() }
        }

    /**
     * The list, or nothing at all.
     *
     * The permission is checked here rather than assumed, for the reason
     * `SystemNotifier` checks `POST_NOTIFICATIONS` where it posts: lint's
     * `MissingPermission` reads one function at a time, so the check has to sit
     * beside the call it guards. It is also the common path -- the user is asked
     * for `READ_PHONE_STATE` once and can say no.
     *
     * The `catch` is still needed behind it. A granted permission is not a
     * promise that an OEM's phone process will answer, and the useful reply to
     * anything it throws back through the binder is the list a phone with one
     * SIM gives (docs/10 §3.7).
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun subscriptions(): List<SubscriptionInfo> {
        val permitted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted) return emptyList()

        return try {
            // Nullable on purpose: the platform documents null for "nothing to
            // report", and this is a Java getter, so nothing but this would
            // make the compiler ask.
            context
                .getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList
                .orEmpty()
        } catch (failure: Exception) {
            emptyList()
        }
    }

    private fun SubscriptionInfo.toSim() =
        Sim(
            subscriptionId = subscriptionId,
            // Blank rather than "null": the platform leaves the name unset on
            // some builds, and the words to show instead are UI text (`Sim`).
            displayName = displayName?.toString().orEmpty(),
            slotIndex = simSlotIndex,
            // 0 is "the platform set none", and it is also fully transparent --
            // drawn, it would be a SIM with an invisible dot.
            colour = iconTint.takeIf { it != NO_TINT },
        )

    private companion object {
        const val NO_TINT = 0
    }
}
