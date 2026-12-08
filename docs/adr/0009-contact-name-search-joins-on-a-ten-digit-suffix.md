# 0009. A contact-name search joins the two providers on a ten-digit number suffix
Date: 2026-12-07 · Status: Accepted

## Context
Step 1.6b (docs/06 §1.6) makes a search for "Sakura" find the messages from
`+919876500000`. Step 1.6a already matches the message store's own `body` and
`address` columns, which finds a bank by its DLT header; what it cannot find is a
*saved* person, because the message store has never heard the name.

The lookup is not the hard part. `ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI`
answers "which numbers belong to a contact whose display name matches this", and
it is the only filter URI the platform documents that returns numbers at all:
`Contacts.CONTENT_FILTER_URI` also matches names, but its rows are aggregate
contacts with no number column, and `PhoneLookup.CONTENT_FILTER_URI` only goes
number to contact, which is the direction `PhoneLookupContactRepository` already
uses.

The hard part is the **join**. The two providers do not agree on how to write a
phone number and nothing makes them:

- The contacts provider hands back what the user typed when they saved the
  contact. `NUMBER` is documented as "the phone number as the user entered it":
  `+91 98765 00000`, `098765 00000`, `98765-00000`.
- `content://sms.address` holds what arrived on the network, which for the same
  person is `+919876500000` on one message and `09876500000` on another. docs/04
  §2 says the column is never normalised, and `IncomingSms` says why: the
  provider stores what arrived, and the canonical-address table that decides
  threading is the provider's, not ours.

So `WHERE address IN (?, ?)` on raw strings misses most of what it should find,
and there is nothing to make it not miss. SQLite has no phone-number function and
no `REGEXP` by default, and the platform's own comparators are no help here:
`PhoneNumberUtils.compare(String, String)` is deprecated as of API 31 in favour
of `areSamePhoneNumber(String, String, String)`, which needs API 31 against this
project's minSdk 26 — and both are client-side, so neither can perform a join
inside a provider query. Using one would mean reading every message on the phone
into the app process and comparing in Kotlin, which is the opposite of what
docs/04 §7's 200-row cap exists for.

`NORMALIZED_NUMBER` looks like the answer and is not. It is the E.164 form, and
the documentation says: "This value can be omitted in which case the provider
will try to automatically infer it. (It'll be left null if the provider fails to
infer.)" A nullable column still needs the `NUMBER` fallback, so it buys an extra
column and no guarantee.

## Decision
A contact's number is matched against `address` on its **last ten digits**, as a
trailing `LIKE`.

`addressSuffixPatterns` (in `:core:data`) turns each number into
`%<last ten digits>`, after `Char::isDigit`, and `TelephonySmsDataSource.search`
ORs one `address LIKE ?` per pattern onto 1.6a's existing body and address
clauses — one selection, so a row that matches two ways is one result.

Ten digits because that is the length of an Indian mobile number, and because
everything in front of them — `+91`, `0`, `0091`, a space, a dash — is a way of
writing the same subscriber. **This is already this app's answer to the same
question in another place.** `SenderParser.phoneSenderKey` keys a user's category
override on the last ten digits so that `+919876543210` and `09876543210` are one
sender (docs/05 §4). 1.6b matches that rule rather than inventing a second one,
and the two constants — `SenderParser.SENDER_KEY_PHONE_DIGITS` and
`AddressSuffixMatch.SUFFIX_DIGITS` — are deliberately duplicated rather than
shared, because `:core:data` may not depend on `:core:classifier` (docs/03 §1)
and moving a classifier internal into `:core:model` to share one integer is a
bigger change to the module graph than the integer is worth. Both carry a comment
naming the other.

Three things fall out of the rule and are part of the decision:

- **A number that cannot supply ten digits is left out of the selection.** What
  justifies a suffix is a fixed-length subscriber number sitting at the end of
  every spelling of it. A short code — `121`, `56767` — has no such tail, and
  `%121` matches one number in a thousand.
- **`NORMALIZED_NUMBER` is never read.** Under a suffix rule it cannot change the
  answer: the last ten digits of `+919876500000` and of `098765 00000` are the
  same ten digits. The projection is `NUMBER` alone.
- **The `LIKE` these patterns go into carries no `ESCAPE` clause**, alone among
  the `LIKE`s in this app. A pattern of `%` and ten characters that have been
  through `Char::isDigit` has nothing in it for `LIKE` to read as a wildcard.
  Everything built from what the *user* typed still goes through `likeContains`
  and `LIKE_ESCAPE_CLAUSE`, and the difference between the two is exactly who
  wrote the string.

The number of patterns is capped at **20**, while reading the contacts cursor, in
`PhoneLookupContactRepository.numbersNamed`. No contacts URI documents a `limit`
query parameter, and a `LIMIT` smuggled into `sortOrder` is something a provider
may quote or reject, so the cap is applied the same way 1.6a's is: by stopping at
20 rows of the cursor.

## Consequences
- **The scan was already there; this adds comparisons to it.** A trailing `LIKE`
  cannot use an index on `address`. Neither can 1.6a's two `%...%` clauses, so the
  search was already a full scan of `content://sms` before 1.6b, and what each
  extra number costs is one more string comparison per row — about a million more
  at the 50,000 messages docs/04 §6 budgets for, an order of magnitude under the
  two scans running anyway. That is why 20 is a cap and not a guideline: the cost
  is linear in the number of numbers and the caller cannot undo it afterwards.
- **A short suffix is the false positive this rule would have had.** It is
  avoided by dropping numbers shorter than ten digits rather than by matching
  them loosely, and the price is that a contact saved under a short code is not
  findable by *name*. It is still findable by number: 1.6a matches `address`
  against the query directly, so typing `121` finds it. The same applies to a
  national number shorter than ten digits, which some countries outside India
  have.
- **Ten digits of agreement is the residual false-positive risk, and it is
  small.** Two different numbers must share their last ten digits to collide: in
  India, where the subscriber number *is* ten digits, that means they are the same
  number. Across countries it means two subscribers whose national numbers agree
  to ten digits, which is possible and vanishingly unlikely in one person's
  address book. An eleven-or-more-digit number — a US `+14155550123`, a UK
  `+442079460958` — matches correctly, because its last ten digits are stable
  across every spelling too.
- **Digits *after* the subscriber number defeat the suffix.** A number saved with
  an extension or a DTMF tail (`98765 00000,,1234`) reduces to the wrong ten
  digits. This is already true of `SenderParser.phoneSenderKey`, and E.164 could
  not have helped: it cannot represent an extension either.
- **Which 20 numbers is arbitrary**, and that is unlike the message cap. A capped
  search keeps the newest 200 because it asks the provider for `date DESC`; this
  URI documents no useful order, says in as many words that it "doesn't sort
  results based on contacts frequency", and does not explicitly guarantee the
  inherited columns one might sort on. So a one-letter query finds *some* of the
  people whose names contain it. By two or three characters it is a name again.
- **A photo message is not findable by its sender's name.** An MMS row has no
  address column at all — the sender is in `content://mms/{id}/addr`, which the
  provider answers one message at a time — so there is no column to put this
  `LIKE` on. That is the same wall 1.6a hit searching photos by sender (docs/04
  §7), and it is the provider's shape rather than a decision. Sakura's photo is
  found by the words in it.
- **A revoked `READ_CONTACTS` narrows a search instead of failing it.** The name
  half answers with no numbers, the body and address halves answer as usual, and
  nothing is cached — so the next search after the user grants the permission
  sees it. The same degradation as 1.2a's.
- **Whether the contacts filter is a prefix, a substring or a token is still
  unknown.** The page says the filter applies to display names and never says
  how. `FakeContactsProvider` therefore does not emulate it: the test asserts the
  URI this app asks for, and docs/07 §7.2 carries the row a phone still owes.

## Alternatives considered
- **`WHERE address IN (?, ?)` on the numbers as saved.** One indexed equality per
  number and no scan added. Rejected because it is wrong, not because it is slow:
  it finds a message only when the user happened to save the number in the exact
  spelling the carrier delivered it in, which is the minority of cases and
  silently so — the search looks like it works and quietly misses half a thread.
- **Normalise the `address` column on write, so both sides are E.164.** Then the
  join is an equality. Rejected: docs/04 §2 and ADR-0002 put the provider in
  charge of that column, every other SMS app reads it, and rewriting what arrived
  loses FR-M20's "the sender address as it arrived". It would also only fix
  messages received from here on.
- **Keep an app-side table of number to contact, normalised on both sides.**
  Phase 2 has an encrypted DB and this would live in it. Rejected for v1: it
  duplicates contact data the user has not asked this app to copy (NFR-1's
  spirit), and it has to be kept in step with a provider that changes under it.
- **`PhoneNumberUtils.areSamePhoneNumber`, over every message.** The platform's
  own libphonenumber-backed comparison, which is better than ten digits. Rejected
  because it cannot be part of a query: using it means reading the whole message
  store into the app process per keystroke. It also needs API 31 against minSdk
  26, and its country code is documented lowercase where `formatNumberToE164`
  documents upper case — a trap worth recording even though the method is not
  used.
- **A longer or shorter suffix than ten.** Shorter trades a real false-positive
  rate for contacts this rule already declines to match. Longer stops matching
  `09876500000` against `+919876500000`, which is the whole problem.
- **Search names and numbers both through the contacts filter** (leaving
  `search_phone_number` at its default `1`). Rejected: 1.6a already matches the
  message store's `address` against the query, so the contacts provider's number
  matching can only find messages that match is already finding, at the cost of a
  round trip returning every number that contains the typed digits.
