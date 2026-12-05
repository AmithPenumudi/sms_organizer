package app.smsorganizer.core.telephony

import android.Manifest
import android.app.Application
import android.content.Context
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSubscriptionManager.SubscriptionInfoBuilder

/**
 * TC-TX-04's SIM-list half (docs/07 §3.8): what the picker is offered, and in
 * what order.
 *
 * Against Robolectric's `SubscriptionManager` shadow rather than a fake of our
 * own, because everything worth testing here is the platform's shape -- which
 * getter holds the name, that the list can be null, that a slot is counted from
 * 0 while the user counts from 1.
 */
@RunWith(RobolectricTestRunner::class)
class PlatformSimRepositoryTest {
    /**
     * Granted for every case but the one that asks what happens without it.
     * Robolectric starts with nothing granted, which is the same state a phone
     * is in before the user has answered the dialog.
     */
    @Before
    fun grantReadPhoneState() {
        shadowOf(ApplicationProvider.getApplicationContext<Context>() as Application)
            .grantPermissions(Manifest.permission.READ_PHONE_STATE)
    }

    @Test
    fun `both SIMs of a dual-SIM phone are offered, named and coloured`() =
        runTest {
            seed(
                sim(id = 3, slot = 0, name = "Jio", colour = 0xFFD32F2F.toInt()),
                sim(id = 8, slot = 1, name = "Airtel", colour = 0xFF1976D2.toInt()),
            )

            val sims = repository().activeSims()

            assertThat(sims.map { it.subscriptionId }).containsExactly(3, 8).inOrder()
            assertThat(sims.map { it.displayName }).containsExactly("Jio", "Airtel").inOrder()
            assertThat(sims.map { it.slotIndex }).containsExactly(0, 1).inOrder()
            assertThat(sims.first().colour).isEqualTo(0xFFD32F2F.toInt())
        }

    /**
     * `SubscriptionManager` returns subscriptions in the order it happens to
     * hold them, and a user who swapped the SIM in slot 1 gets the newer
     * subscription id on the older slot. The picker says "SIM 1" and "SIM 2"
     * from the slot, so the list is sorted by slot or the two disagree.
     */
    @Test
    fun `the list comes back in slot order, whatever order the platform held it in`() =
        runTest {
            seed(
                sim(id = 11, slot = 1, name = "Airtel"),
                sim(id = 4, slot = 0, name = "Jio"),
            )

            assertThat(repository().activeSims().map { it.slotIndex }).containsExactly(0, 1).inOrder()
        }

    /**
     * A phone with one SIM is the common case, and it must not be offered a
     * choice of one. That decision is the caller's, so all this asserts is that
     * one SIM comes back as one SIM.
     */
    @Test
    fun `a single-SIM phone reports one SIM`() =
        runTest {
            seed(sim(id = 2, slot = 0, name = "Jio"))

            assertThat(repository().activeSims()).hasSize(1)
        }

    /**
     * No SIM in the tray, no telephony hardware, or `READ_PHONE_STATE` refused:
     * the platform answers with an empty list or with null, and neither is an
     * error. The screen then offers no picker and sends on the default.
     */
    @Test
    fun `a phone with no active subscription offers nothing`() =
        runTest {
            seed()

            assertThat(repository().activeSims()).isEmpty()
        }

    /**
     * The one case the shadow cannot be made to produce by seeding: the
     * platform's getter is documented to return null, and Kotlin's
     * platform-type checking would not catch it -- `activeSubscriptionInfoList`
     * is a Java getter, so it comes through as nullable only if the code says
     * so.
     */
    @Test
    fun `a null list from the platform is an empty list, not a crash`() =
        runTest {
            shadowOf(subscriptionManager()).setActiveSubscriptionInfoList(null)

            assertThat(repository().activeSims()).isEmpty()
        }

    /**
     * A SIM with no name is not a SIM with the name "null". The platform leaves
     * `displayName` empty on some builds, and the words to show instead are the
     * UI's ("SIM 1", from the slot) -- so this layer passes the blank through
     * rather than inventing anything (`Sim.displayName`).
     */
    @Test
    fun `a SIM the platform did not name comes back blank, not null`() =
        runTest {
            seed(sim(id = 5, slot = 0, name = null))

            assertThat(repository().activeSims().single().displayName).isEmpty()
        }

    /**
     * `iconTint` is an opaque ARGB int on a real phone and 0 on a build that
     * never set one. Zero is fully transparent, so drawing it would be a SIM
     * with an invisible dot; null says "no colour" and lets the UI use its own.
     */
    @Test
    fun `no tint from the platform is no colour, not transparent black`() =
        runTest {
            seed(sim(id = 5, slot = 0, name = "Jio", colour = 0))

            assertThat(repository().activeSims().single().colour).isNull()
        }

    /**
     * `READ_PHONE_STATE` is outside the SMS permission group, so holding the
     * role does not grant it and the user can refuse it on its own. A refusal
     * costs them the picker and the badge, and nothing else: no exception, no
     * empty screen, and the message still goes out on the platform's default
     * SIM.
     */
    @Test
    fun `a refused READ_PHONE_STATE offers no SIMs rather than failing`() =
        runTest {
            seed(sim(id = 3, slot = 0, name = "Jio"), sim(id = 8, slot = 1, name = "Airtel"))
            shadowOf(ApplicationProvider.getApplicationContext<Context>() as Application)
                .denyPermissions(Manifest.permission.READ_PHONE_STATE)

            assertThat(repository().activeSims()).isEmpty()
        }

    private fun seed(vararg sims: SubscriptionInfo) {
        shadowOf(subscriptionManager()).setActiveSubscriptionInfoList(sims.toList())
    }

    private fun sim(
        id: Int,
        slot: Int,
        name: String?,
        colour: Int = 0xFF000000.toInt(),
    ): SubscriptionInfo =
        SubscriptionInfoBuilder
            .newBuilder()
            .setId(id)
            .setSimSlotIndex(slot)
            .setDisplayName(name)
            .setIconTint(colour)
            .buildSubscriptionInfo()

    private fun TestScope.repository() = PlatformSimRepository(context(), StandardTestDispatcher(testScheduler))

    private fun subscriptionManager() = context().getSystemService(SubscriptionManager::class.java)

    private fun context() = ApplicationProvider.getApplicationContext<Context>()
}
