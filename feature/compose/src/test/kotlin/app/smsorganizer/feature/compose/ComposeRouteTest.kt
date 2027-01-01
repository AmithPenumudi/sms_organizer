package app.smsorganizer.feature.compose

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The seam between the ViewModel and the screen: what happens after a message
 * has actually gone (TC-TX-05).
 *
 * Worth its own test rather than being left to the two sides' own tests,
 * because "navigate once, and only once" is a property of neither side alone.
 * A one-shot event read as state is the classic way to open the same screen
 * twice -- once when it is set, and again on the next recomposition.
 */
@RunWith(RobolectricTestRunner::class)
class ComposeRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val contacts = FakeContactRepository()
    private val launched = mutableListOf<Intent>()
    private var requestCode = -1
    private var noPickerApp = false

    private val registry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (noPickerApp) throw ActivityNotFoundException()
                this@ComposeRouteTest.requestCode = requestCode
                launched += input as Intent
            }
        }

    /** TC-CONT-04: the system's picker for one phone number, and its answer in the box. */
    @Test
    fun `choosing a contact opens the phone picker and puts the number in the box`() {
        contacts.permitted = false
        contacts.picked = mapOf(PICKED to "+919876500001")
        show(address = null)

        compose.onNodeWithTag(ComposeTestTags.PICK_CONTACT, useUnmergedTree = true).performClick()
        compose.waitForIdle()

        val intent = launched.single()
        assertThat(intent.action).isEqualTo(Intent.ACTION_PICK)
        assertThat(intent.type).isEqualTo(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE)

        compose.runOnUiThread {
            registry.dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.parse(PICKED)))
        }
        compose.waitForIdle()

        compose.onNodeWithTag(ComposeTestTags.RECIPIENT).assertTextContains("+919876500001")
    }

    @Test
    fun `backing out of the picker changes nothing and says nothing`() {
        show()

        compose.onNodeWithTag(ComposeTestTags.PICK_CONTACT, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.runOnUiThread { registry.dispatchResult(requestCode, Activity.RESULT_CANCELED, null) }
        compose.waitForIdle()

        compose.onNodeWithTag(ComposeTestTags.RECIPIENT).assertTextContains("+919876500000")
        compose.onNodeWithText(FAILED).assertDoesNotExist()
    }

    @Test
    fun `a phone with nothing to pick from says so instead of crashing`() {
        noPickerApp = true
        show()

        compose.onNodeWithTag(ComposeTestTags.PICK_CONTACT, useUnmergedTree = true).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(FAILED).assertExists()
    }

    @Test
    fun `sending opens the thread the message landed in, once`() {
        messages.threadIdFor = { 42L }
        val opened = mutableListOf<Long>()
        show(onSent = { opened += it })

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()
        // A second composition pass: the event must not still be sitting there
        // waiting to fire again.
        compose.waitForIdle()

        assertThat(opened).containsExactly(42L)
    }

    @Test
    fun `nothing is opened until something has been sent`() {
        val opened = mutableListOf<Long>()
        show(onSent = { opened += it })

        compose.waitForIdle()

        assertThat(opened).isEmpty()
    }

    /**
     * TC-TX-11: the row could not be marked failed, so the thread offers no Retry for an hour and the screen must
     * not say it does. Fakes; found by reading.
     */
    @Test
    fun `a stored message with no Retry yet is not offered one`() {
        gateway.failure = IllegalStateException("no SIM")
        messages.recordSendOutcomeFailure = IllegalStateException("provider refused the update")
        show()

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()

        compose.onNodeWithText("in about an hour", substring = true).assertExists()
        compose.onNodeWithText("where you can try again", substring = true).assertDoesNotExist()
    }

    /** Where the row is marked failed, Retry is there now and the screen still says so. */
    @Test
    fun `a stored message marked failed can be tried again at once`() {
        gateway.failure = IllegalStateException("no SIM")
        show()

        compose.onNodeWithTag(ComposerTestTags.SEND).performClick()
        compose.waitForIdle()

        compose.onNodeWithText("where you can try again", substring = true).assertExists()
    }

    private fun show(
        address: String? = "+919876500000",
        onSent: (Long) -> Unit = {},
    ) {
        val viewModel =
            ComposeViewModel(
                sendMessage = SendMessage(messages, gateway, RecipientGuard { true }) { NOW },
                simRepository = FakeSimRepository(),
                scheduleMessage =
                    ScheduleMessage(
                        FakeScheduledMessageRepository(),
                        FakeAlarmScheduler(),
                        RecipientGuard { true },
                        { NOW },
                    ) { _, _ -> },
                contacts = contacts,
                address = address,
                body = "on my way",
            )

        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                SmsOrganizerTheme(dynamicColor = false) {
                    ComposeRoute(viewModel = viewModel, onBack = {}, onSent = onSent)
                }
            }
        }
    }

    private companion object {
        const val PICKED = "content://com.android.contacts/data/phones/7"
        const val FAILED = "Couldn't get a number from contacts. Type it instead."

        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L
    }
}
