# 0012. Add-to-contacts is two intents, and the lookup key rides along with the name
Date: 2026-12-10 · Status: Accepted

*Numbered 0012 and not 0011: step 1.7b's open PR had already taken 0011 for
"forwarding is a prefilled composer". Two branches claiming one number is a
collision git cannot see -- the filenames differ -- so this one moved rather
than renumbering theirs.*

## Context
FR-M17 is one sentence with two halves: "Add an unsaved number to contacts, **or
open the existing contact**, from a conversation and from the inbox row." Step
1.7c builds it, and three things have to be decided before a line of it is
written.

**Which intent opens a contact.** Android offers more than one way and
documents them unevenly:

- `Intent.ACTION_VIEW` with the contact's `content:` uri as the intent data.
  The Common Intents page's "View a contact" row says exactly that -- "To
  display the details for a known contact, use the `ACTION_VIEW` action and
  specify the contact with a `content:` URI as the intent data" -- and gives the
  MIME type as "None. The type is inferred from the contact URI."
- `ContactsContract.QuickContact.ACTION_QUICK_CONTACT`, whose own documentation
  is "Action used to launch the system contacts application and bring up a
  QuickContact dialog for the provided `Contacts` entry" and which **never says
  what uri to put in the intent**. The uri form is documented one level away, on
  the `showQuickContact(...)` methods, whose `lookupUri` parameter is "A
  `ContactsContract.Contacts.CONTENT_LOOKUP_URI` style `Uri` that describes a
  specific contact to feature in this dialog".
- `ContactsContract.Intents.SHOW_OR_CREATE_CONTACT`, which claims to do both
  halves of FR-M17 from one `tel:` uri.

**Which intent adds one, and with what MIME type.** Here two current pages of
Android's own documentation contradict each other:

- "Modify contacts using intents" -- the page about this exact task -- says
  "create a new `Intent` object with the action `Intents.Insert.ACTION`. Set the
  MIME type to `RawContacts.CONTENT_TYPE`", and explains why in the sentence
  above it: "Inserting a contact using the contacts app inserts a new *raw*
  contact into the Contacts Provider's `ContactsContract.RawContacts` table."
- The Common Intents page's "Insert a contact" row says "use the `ACTION_INSERT`
  action, specify `Contacts.CONTENT_TYPE` as the MIME type".

Both name the same action: `ContactsContract.Intents.Insert.ACTION` is
`"android.intent.action.INSERT"`, which is `Intent.ACTION_INSERT`. They disagree
only about the type. Neither page acknowledges the other.

**Where the contact's address comes from.** Opening a contact needs something
that identifies it. `PhoneLookupContactRepository` already queries
`PhoneLookup.CONTENT_FILTER_URI` for every sender the inbox draws, and until now
read two columns out of it: the display name and the photo uri.

## Decision
**Two intents, built from a `ContactTarget` the domain layer decides.**

- *Open* is `Intent(Intent.ACTION_VIEW, lookupUri)`, with no MIME type.
- *Add* is `Intent(ContactsContract.Intents.Insert.ACTION)` with
  `type = ContactsContract.RawContacts.CONTENT_TYPE`,
  `Insert.PHONE` set to the address exactly as it arrived, and
  `Insert.PHONE_TYPE` set to `Phone.TYPE_MOBILE`.
- Neither carries `FLAG_ACTIVITY_NEW_TASK`.

**The lookup uri is read in the `PhoneLookup` query that was already being
made.** The projection grows from two columns to four: `LOOKUP_KEY` and
`CONTACT_ID` join the name and the photo, and `Contacts.getLookupUri(contactId,
lookupKey)` turns them into the uri `Contact.lookupUri` carries. It is therefore
cached and invalidated exactly as the name is, by the same `ContentObserver`.

Four things fall out and are part of the decision:

- **`ACTION_VIEW` over `ACTION_QUICK_CONTACT`,** although the quick-contact
  sheet is the nicer surface. The reason is testability, and it is not a
  technicality: docs/07 §3.16 says what this step may claim -- "this exact
  intent, with this extra" -- and the only documented way to reach QuickContact
  is `showQuickContact()`, which *builds and sends* the intent itself. An intent
  this app does not build is an intent no test can assert. `ACTION_VIEW`'s uri
  form, by contrast, is documented on the page about sending it. If a later step
  wants the sheet, the change is one line in `contactsAppIntent` and one test.
- **`SHOW_OR_CREATE_CONTACT` is not used**, although it is the shortest route.
  It collapses the two states into one, and the two states are the feature:
  TC-CONT-01 is about the *offer* being right before the user taps it, and a
  menu item that says "Add to contacts" for somebody already saved is wrong
  whatever the contacts app then does about it.
- **`RawContacts.CONTENT_TYPE` wins the contradiction**, because the page that
  names it is the page about this task and it gives a reason the other does not:
  what the contacts app inserts is a raw contact. Recorded here because the next
  reader will find the other page and think this is a bug. Both resolve against
  AOSP Contacts in practice; the risk, if any, is an OEM contacts app that
  filters on only one of the two, and that is docs/07 §7.2's row.
- **`PHONE_TYPE` is `TYPE_MOBILE`**, which is an inference and a safe one: this
  app knows the number because it carried an SMS. The contacts app shows the
  type in a dropdown the user is looking at, so a wrong guess costs one tap.

**Which sender may be offered any of this is `SenderParser`'s answer and not a
new rule.** `contactTargetFor` (in `core:domain`) offers the action only for
`SenderKind.PHONE_NUMBER`.

## Consequences
- **No `FLAG_ACTIVITY_NEW_TASK` means the caller must be an activity.** The
  platform refuses a `startActivity` from any other context without that flag --
  `AndroidRuntimeException`, not the `ActivityNotFoundException` the helper
  catches. Both callers pass `LocalContext.current` from inside a composition
  the activity hosts, which is one, and `ContactsAppTest` exercises it with one
  rather than with the application context. The flag is excluded deliberately:
  TC-CONT-01's second half is the user coming *back* to the screen they left,
  and a new task is how Back stops doing that.
- **This step adds no second notion of what a phone number is, and does not
  touch ADR-0010's.** The two answer different questions in different places.
  ADR-0010's ten-digit suffix exists because a *SQL selection* cannot call the
  platform's number matcher; "is anybody saved under this address" is asked of
  `PhoneLookup`, which **is** that matcher. Unifying them would mean replacing a
  correct platform call with this repo's approximation of it. What the two do
  share is `SenderParser`: 1.6b's suffix matches `phoneSenderKey`'s rule by
  construction, and this step asks `SenderParser` directly.
- **The number is handed over unnormalised.** `Insert.PHONE` gets the address as
  it arrived, so what the contacts app shows is what the thread shows. The
  ten-digit rule decides that two spellings are one sender; it is not a licence
  to put a third spelling in front of the user.
- **`CONTACT_ID`, not `_ID`.** `PhoneLookup` inherits `CONTACT_ID` from
  `PhoneLookupColumns`, documented as "A reference to the
  `ContactsContract.Contacts._ID` that this data belongs to". What `_ID` means
  on a `CONTENT_FILTER_URI` row the page never states -- it labels it "Contact
  ID" in the join table and promises nothing -- and a lookup uri built on the
  wrong id addresses the wrong contact.
- **A contact with no lookup key is offered nothing**, rather than offered
  "add". `getLookupUri` is documented as returning null "if unable to construct
  a valid lookup URI from the provided parameters", and a contact exists, so
  adding would make a second row under one number. The name and photo the screen
  is already showing are unaffected.
- **A managed-profile lookup is out of scope and would be wrong here.**
  `PhoneLookup`'s page says that for the enterprise filter uri "`CONTACT_ID` and
  `LOOKUP_KEY` will be replaced with artificial values ... do not use them in
  places that do not explicitly say they accept them." This app queries the
  ordinary `CONTENT_FILTER_URI`, so the values are real ones; a later step that
  reaches for the enterprise uri has to re-read that sentence before reusing
  this uri.
- **Nothing comes back.** The contacts app may save, edit or be cancelled, and
  this app is not told which. What the user sees on returning is the name
  appearing, through the contacts `ContentObserver` that
  `PhoneLookupContactRepository` has had since step 1.2a. That is the whole of
  TC-CONT-01's second half, and it is why this step builds no cache of its own.

## Alternatives considered
- **A `startActivityForResult` (or `ActivityResultContract`) round trip**, so
  the app knows whether a contact was saved. Rejected: there is nothing to do
  with the answer. The row refreshes from the provider either way, and the
  contacts app is not obliged to return anything meaningful.
- **Querying the lookup key only when the user taps "Open contact".** One fewer
  column on every inbox row's lookup. Rejected: the *offer* depends on having
  one (a contact with no key is offered nothing), so the question has to be
  answered before the menu is drawn, not after it is tapped. It would also be a
  second IPC round trip for a row that just made one.
- **A `tel:` uri with `SHOW_OR_CREATE_CONTACT`,** letting the contacts app
  decide which of the two states applies. Rejected above: it moves the decision
  out of the only place that can put the right words on the menu item.
- **`ACTION_INSERT_OR_EDIT`**, which the same page documents with
  `Contacts.CONTENT_ITEM_TYPE` and no data uri. Rejected for the same reason:
  it is the one-intent answer to a two-state question.
