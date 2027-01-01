package app.smsorganizer.core.designsystem

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import android.util.Log
import androidx.core.net.toUri
import app.smsorganizer.core.model.ContactTarget

/**
 * Hands the user to the contacts app, to save a number or to see the contact it
 * already has (FR-M17, TC-CONT-01).
 *
 * Here rather than in either screen for the reason [copyToClipboard] is here:
 * two screens offer this -- the inbox's selection menu and the open thread's app
 * bar -- a feature may not import another feature (docs/03 §1), and an intent
 * built in one copy of the code and corrected in the other is exactly the drift
 * this module exists to prevent. It takes a `ContactTarget` and a `Context`, so
 * the module still sees only `core:model`.
 *
 * **It decides nothing.** Which of the two states a sender is in is
 * `contactTargetFor`'s answer in `core:domain`, because it needs the contacts
 * provider and `SenderParser`, and this module may see neither.
 *
 * **This is the one write in the step, and this app cannot see its result.** The
 * user may save the contact, edit it first, or press Back; nothing comes back
 * either way, which is what makes it an effect rather than state and so what
 * lets it live in the screen (step 1.7a's paragraph about the clipboard applies
 * word for word). What the user sees on returning is the row's name changing,
 * and that arrives the ordinary way: the contacts `ContentObserver` in
 * `PhoneLookupContactRepository` clears its cache and every open `Flow`
 * re-resolves.
 */
fun openInContactsApp(
    context: Context,
    target: ContactTarget,
) {
    try {
        context.startActivity(contactsAppIntent(target))
    } catch (noContactsApp: ActivityNotFoundException) {
        // A phone with no contacts app is rare and possible -- a stripped AOSP
        // build, or one where the user has disabled it -- and the only honest
        // answer is to do nothing visible. There is nothing to retry, nothing
        // to persist and no second way to save a contact, so a snackbar would
        // say "that cannot be done here" to a user who cannot act on it. The
        // number is not logged (CLAUDE.md); the exception's own message does not
        // carry it either, because the insert intent holds the number in an
        // extra rather than in its data uri.
        Log.w(TAG, "no activity for ${target.javaClass.simpleName}", noContactsApp)
    }
}

/**
 * The intent [openInContactsApp] sends, which is the whole of what this app
 * decides -- the contacts app's behaviour is not ours to test (docs/07 §3.16).
 *
 * `internal`, and asserted directly by `ContactsAppTest`, for step 1.6a's
 * reason: the screens that call this run on Robolectric and can see *that* an
 * activity was started, but which extras are on it is a claim worth making
 * where it is made.
 *
 * **Two intents, because the two states are different requests.**
 *
 * - *Open* is `ACTION_VIEW` on the contact's lookup uri. The Common Intents
 *   page documents exactly this -- "To display the details for a known contact,
 *   use the `ACTION_VIEW` action and specify the contact with a `content:` URI
 *   as the intent data" -- and gives the MIME type as "None. The type is
 *   inferred from the contact URI", so nothing is set. `QuickContact`'s
 *   `ACTION_QUICK_CONTACT` is the other candidate and is not used: its own
 *   documentation never says what uri to put in the intent (only
 *   `showQuickContact`, which builds *and sends* the intent itself, does), and
 *   an intent this app cannot build is an intent no test can assert.
 * - *Add* is `ContactsContract.Intents.Insert.ACTION` with
 *   `RawContacts.CONTENT_TYPE` and the number in `Insert.PHONE`, which is what
 *   "Modify contacts using intents" asks for: "create a new `Intent` object
 *   with the action `Intents.Insert.ACTION`. Set the MIME type to
 *   `RawContacts.CONTENT_TYPE`", and "If you already have details for the
 *   contact, such as a phone number ... use the appropriate constant from
 *   `Intents.Insert`". The Common Intents page says `Contacts.CONTENT_TYPE`
 *   instead, which is a genuine contradiction between two current pages; the
 *   task-specific one wins, and ADR-0012 records it.
 *
 * `PHONE_TYPE` is `TYPE_MOBILE` because of how this app came to know the
 * number: it carried an SMS. The contacts app shows the type in a dropdown the
 * user is looking at, so a wrong guess costs one tap and the right one costs
 * none.
 *
 * No `FLAG_ACTIVITY_NEW_TASK`, deliberately: TC-CONT-01's second half is the
 * user coming *back* to the screen they left, and a new task is how that stops
 * being what Back does. The price is that [openInContactsApp] has to be called
 * with an **activity** context -- the platform refuses a `startActivity` from
 * any other kind without that flag, and throws `AndroidRuntimeException` rather
 * than the `ActivityNotFoundException` caught above. Both callers pass
 * `LocalContext.current` from inside a composition the activity hosts, which is
 * one; `ContactsAppTest` exercises it with one for that reason.
 */
internal fun contactsAppIntent(target: ContactTarget): Intent =
    when (target) {
        is ContactTarget.Saved -> {
            Intent(Intent.ACTION_VIEW, target.lookupUri.toUri())
        }

        is ContactTarget.Unsaved -> {
            Intent(ContactsContract.Intents.Insert.ACTION).apply {
                type = ContactsContract.RawContacts.CONTENT_TYPE
                putExtra(ContactsContract.Intents.Insert.PHONE, target.number)
                putExtra(
                    ContactsContract.Intents.Insert.PHONE_TYPE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                )
            }
        }
    }

private const val TAG = "SmsOrg/Ui"
