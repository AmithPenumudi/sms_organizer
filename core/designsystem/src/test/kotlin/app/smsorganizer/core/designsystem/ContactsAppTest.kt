package app.smsorganizer.core.designsystem

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import app.smsorganizer.core.model.ContactTarget
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * TC-CONT-01 and TC-CONT-02's hand-off (docs/07 §3.16, step 1.7c): the exact
 * intent this app sends the contacts app, and nothing about what that app then
 * does with it.
 *
 * **The intent is asserted, never launched for real.** What is ours is the
 * action, the MIME type, the data uri and the extras; whether a contacts app
 * pre-fills its form from them is that app's contract with the platform, and a
 * test of it here would be a test of Robolectric.
 *
 * Here and not only through the two screens that call it, for the reason
 * `SensitiveClipboardTest` gives: a claim made at one layer and repeated above
 * is a claim the lower layer is no longer being held to -- step 1.6a's lesson.
 * Both screens can see that *an* activity was started; which extras rode on it
 * is settled here.
 *
 * Every number is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class ContactsAppTest {
    /**
     * An **activity** context, which is what the screens pass
     * (`LocalContext.current` inside a composition the activity hosts).
     *
     * Not the application context, and the difference is not a test detail:
     * without `FLAG_ACTIVITY_NEW_TASK` the platform refuses a `startActivity`
     * from outside an activity, with `AndroidRuntimeException` -- and that flag
     * is the one TC-CONT-01's second half forbids, because it is how Back stops
     * coming back to the thread the user left. So the caller being an activity
     * is part of the contract, and this is where it is exercised.
     */
    private val context: Context by lazy {
        Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    // ---- Adding an unsaved number ----

    @Test
    fun `adding a number asks the contacts app for a new contact`() {
        val intent = contactsAppIntent(ContactTarget.Unsaved("+919876500000"))

        // The action and the type together: the action alone is shared with
        // every other insert on the phone, and it is the MIME type that says
        // which provider's insert screen is wanted (docs/07 §3.16).
        assertThat(intent.action).isEqualTo(ContactsContract.Intents.Insert.ACTION)
        assertThat(intent.type).isEqualTo(ContactsContract.RawContacts.CONTENT_TYPE)
    }

    @Test
    fun `adding a number pre-fills it`() {
        val intent = contactsAppIntent(ContactTarget.Unsaved("+919876500000"))

        // The whole point of the feature: without this extra the user is handed
        // an empty new-contact form and has to type the number they were
        // looking at (TC-CONT-01).
        assertThat(intent.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo("+919876500000")
    }

    @Test
    fun `the number is pre-filled exactly as it arrived`() {
        val intent = contactsAppIntent(ContactTarget.Unsaved("09876500000"))

        // Not normalised to `+91...`. The ten-digit suffix rule (ADR-0010) is
        // how this app decides two spellings are one sender; it is not a licence
        // to rewrite what the user is looking at into a number no message in the
        // thread shows.
        assertThat(intent.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo("09876500000")
    }

    @Test
    fun `an added number is offered as a mobile number`() {
        val intent = contactsAppIntent(ContactTarget.Unsaved("+919876500000"))

        // Because of how this app knows the number: it carried an SMS. The
        // contacts app shows the type in a dropdown the user is looking at, so a
        // wrong guess would cost one tap.
        assertThat(intent.getIntExtra(ContactsContract.Intents.Insert.PHONE_TYPE, -1))
            .isEqualTo(ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
    }

    @Test
    fun `adding a number names no contact to open`() {
        val intent = contactsAppIntent(ContactTarget.Unsaved("+919876500000"))

        // An insert carries no data uri (the Common Intents page's insert row
        // lists none), and one here would point at a contact that does not
        // exist.
        assertThat(intent.data).isNull()
    }

    // ---- Opening a contact that already exists ----

    @Test
    fun `opening a contact views its lookup uri`() {
        val lookupUri = ContactsContract.Contacts.getLookupUri(11, "0r7-4A94").toString()

        val intent = contactsAppIntent(ContactTarget.Saved(lookupUri))

        assertThat(intent.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent.data).isEqualTo(Uri.parse(lookupUri))
    }

    @Test
    fun `opening a contact sets no MIME type and pre-fills nothing`() {
        val lookupUri = ContactsContract.Contacts.getLookupUri(11, "0r7-4A94").toString()

        val intent = contactsAppIntent(ContactTarget.Saved(lookupUri))

        // "None. The type is inferred from the contact URI" -- a type set here
        // would narrow the match for no gain. And nothing is pre-filled: this is
        // a contact that exists, not a form.
        assertThat(intent.type).isNull()
        assertThat(intent.extras).isNull()
    }

    // ---- The hand-off itself ----

    @Test
    fun `the contacts app is started with that intent`() {
        openInContactsApp(context, ContactTarget.Unsaved("+919876500000"))

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(ContactsContract.Intents.Insert.ACTION)
        assertThat(started.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo("+919876500000")
    }

    /**
     * No `FLAG_ACTIVITY_NEW_TASK`. TC-CONT-01's second half is the user coming
     * *back* to the thread they left, and a new task is how that stops being
     * what Back does.
     */
    @Test
    fun `the contacts app is not started in a task of its own`() {
        openInContactsApp(context, ContactTarget.Unsaved("+919876500000"))

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(0)
    }

    /**
     * A phone with no contacts app at all: a stripped build, or one where the
     * user has disabled it. There is nothing to retry and no second way to save
     * a contact, so the only honest answer is to do nothing -- but *crashing* is
     * not that answer, and `startActivity` throws here rather than returning.
     */
    @Test
    fun `a phone with no contacts app is survived`() {
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)

        openInContactsApp(context, ContactTarget.Unsaved("+919876500000"))
    }
}
