package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.util.Log
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.model.Contact
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The contacts provider, in both directions: numbers resolved to contacts
 * through `ContactsContract.PhoneLookup`, and names resolved to numbers through
 * `Phone.CONTENT_FILTER_URI` (step 1.6b). The in-memory cache
 * `02-architecture.md` §3.2 asks for is on the first of those only, for the
 * reason [numbersNamed] gives.
 *
 * `PhoneLookup` rather than a query over the phone table because it is the
 * platform's own number matcher: `+91 98765 43210`, `098765 43210` and
 * `9876543210` are one contact to it, and reimplementing that for India would be
 * a bug factory. It is also strictly number-to-contact -- "this query is highly
 * optimized", and optimized for exactly that -- which is why the other direction
 * needs a different URI rather than the same one read backwards.
 *
 * The cache is not an optimisation to tune later. Every lookup is an IPC round
 * trip into another app's provider, and the inbox resolves a name for every row
 * it draws while a first scan (docs/04 §6) resolves the same few hundred senders
 * over and over.
 */
@Suppress("TooManyFunctions") // One provider, both directions; splitting it would split the cache from its observer.
class PhoneLookupContactRepository(
    private val contentResolver: ContentResolver,
    private val io: CoroutineDispatcher,
    /** Whether `READ_CONTACTS` is granted now. */
    private val permitted: () -> Boolean,
    /**
     * How the observer below is registered. A parameter so a test can stand in for a phone that has not granted
     * `READ_CONTACTS`:
     * the platform refuses the registration itself, on a provider this app does not own, and nothing a JVM test can
     * grant or revoke
     * makes `ContentResolver` do that (docs/08 §7).
     */
    private val observeContacts: (ContentObserver) -> Unit = { observer ->
        contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
    },
) : ContactRepository {
    private val cache = ConcurrentHashMap<String, Cached>()

    /**
     * Clears the whole cache rather than the one changed contact: the
     * notification does not say which number changed, and rebuilding a few
     * hundred entries costs less than the bookkeeping to find out.
     *
     * No handler, so the clear happens on the binder thread -- hopping to the
     * main looper to write one map would be pure overhead. Never unregistered,
     * because this repository lives as long as the process (ADR-0003).
     *
     * **Registered by [startObserving], on the first lookup the platform allows, and not when this class is built.** It
     * was in
     * `init`, and registering an observer on the contacts uri opens the contacts provider, which needs `READ_CONTACTS`:
     * the
     * repository is built from `Application.onCreate` (through the first scan), before the user has been asked for the
     * permission, so on a fresh install the app died at launch with a `SecurityException` and no screen (docs/08 §7).
     */
    private val contactsChanged =
        object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = cache.clear()
        }

    private var observing = false
    private var refusalLogged = false

    /**
     * Registers [contactsChanged] once, and says whether it is registered. **A refusal is not an error and is not
     * remembered**:
     * `READ_CONTACTS` is granted after launch and can be revoked, so the next lookup tries again, and the first one
     * after a grant
     * registers it with no restart.
     *
     * **Nothing is lost by waiting.** The cache holds only answers to lookups that were allowed, and a lookup is
     * allowed only once
     * this has succeeded, so before the first registration there is nothing to invalidate: the staleness a skipped
     * registration
     * would leave (a name that never updates after the user later grants the permission) cannot occur. It is registered
     * **before**
     * the query it serves, so a contact saved between the two is not missed.
     *
     * Logged once at debug level, with no number and no name in it (CLAUDE.md).
     */
    @Synchronized
    private fun startObserving(): Boolean {
        if (observing) return true
        return try {
            observeContacts(contactsChanged)
            observing = true
            true
        } catch (denied: SecurityException) {
            if (!refusalLogged) {
                refusalLogged = true
                Log.d(TAG, "contacts lookups wait for READ_CONTACTS: ${denied.javaClass.simpleName}")
            }
            false
        }
    }

    override fun canReadContacts(): Boolean = permitted()

    /**
     * [lookup]'s question for a caller that must not mistake "cannot tell" for "no": a refusal is a
     * `SecurityException` and a provider that answers no cursor is an `IllegalStateException`. A cached answer
     * stands, since it was read while allowed. A provider that answers **empty** instead of refusing cannot be
     * told from "not saved".
     */
    override suspend fun isSaved(address: String): Boolean =
        address.couldBeAPhoneNumber() &&
            (cache[address]?.let { it.contact != null } ?: withContext(io) { askWhetherSaved(address) })

    private fun askWhetherSaved(address: String): Boolean {
        if (!startObserving()) throw SecurityException("contacts access is refused")
        val cursor = contentResolver.query(lookupUri(address), PROJECTION, null, null, null)
        return checkNotNull(cursor) { "the contacts provider did not answer" }.use { it.moveToFirst() }
    }

    override suspend fun lookup(address: String): Contact? {
        if (!address.couldBeAPhoneNumber()) return null
        val known = cache[address] ?: withContext(io) { queryPhoneLookup(address) }?.also { cache[address] = it }
        return known?.contact
    }

    /**
     * The numbers of the contacts whose display name matches [name] (FR-M11,
     * step 1.6b, TC-SRCH-04).
     *
     * `Phone.CONTENT_FILTER_URI` is the only filter URI the platform documents
     * that returns numbers at all. `Contacts.CONTENT_FILTER_URI` matches "various
     * parts of the contact name" too, but its rows are aggregate contacts and
     * carry no number column, so it would answer the question and then leave the
     * answer unusable.
     *
     * The filter goes in as a path segment, which is what the documentation
     * asks for; `appendPath` encodes it, so a name with a `/` or a `?` in it is
     * a name and not more URI. **What counts as a match is the provider's**:
     * the page says the filter applies to display names and never says whether
     * that is a prefix, a substring or a token, and the two platforms this is
     * tested on could differ. This class does not emulate it -- a fake that did
     * would be testing the fake -- so the test asserts the URI asked for and
     * `07 §7.2` carries the row that a phone still owes.
     *
     * `search_phone_number=0` turns off the half of that filter this app does
     * not want. The URI matches numbers as well as names by default, and step
     * 1.6a already matches `content://sms.address` against the query directly:
     * leaving it on would answer a typed number twice, once by this app's rule
     * and once by the contacts provider's, and the second answer can only find
     * messages the first already found. `search_display_name=1` is the default
     * and is sent anyway, because which of the two searches this is asking for
     * is the whole point of the call and a reader should not have to know a
     * default to see it.
     *
     * Capped at [NAME_NUMBER_LIMIT] while reading the cursor, like every other
     * capped read here, and for the extra reason ADR-0010 gives: each number
     * kept is another `LIKE` against every row of a message-store scan. No
     * `limit` query parameter is used, because the contacts URIs document none
     * and a provider may quote or reject one smuggled into `sortOrder`.
     *
     * **Not cached, unlike [lookup].** A search is a question asked once
     * (docs/06 1.6a), and the keys here would be every prefix of every name the
     * user has ever typed -- "S", "Sa", "Sak" -- so the cache would grow by one
     * entry per keystroke to save one round trip per 250 ms of typing. There is
     * nothing to invalidate either way: the observer above clears the number
     * cache, and this read simply asks again.
     *
     * No projection beyond [Phone.NUMBER]: `DISPLAY_NAME_PRIMARY` would say
     * which contact each number belongs to, and nothing needs it -- what a
     * result is called is resolved from the address it arrived at, by [lookup],
     * the same rule the inbox and the thread title use. The page does not
     * explicitly guarantee the inherited columns on filter results, which is
     * another reason not to read one that buys nothing.
     */
    override suspend fun numbersNamed(name: String): List<String> = withContext(io) { queryNumbersNamed(name) }

    /**
     * Not cached and not observed: one row, asked for once, under the picker's grant and not this app's permission.
     * Spaces, dashes and brackets are taken out, so the number matches the thread it already has.
     */
    @Suppress("SwallowedException") // Either way the answer is "no number", and the screen says so.
    override suspend fun numberAt(uri: String): String? =
        withContext(io) {
            try {
                contentResolver
                    .query(Uri.parse(uri), NUMBER_PROJECTION, null, null, null)
                    ?.use { cursor -> cursor.readNumbers(1).firstOrNull() }
                    ?.let(PhoneNumberUtils::stripSeparators)
                    ?.takeIf { it.isNotBlank() }
            } catch (denied: SecurityException) {
                null
            } catch (unreadable: IllegalArgumentException) {
                // Another app's picker may answer with a row that has no number column.
                null
            }
        }

    /** Empty when the read was refused, which leaves a search matching bodies and addresses. */
    @Suppress("SwallowedException")
    private fun queryNumbersNamed(name: String): List<String> =
        try {
            contentResolver
                .query(nameFilterUri(name), NUMBER_PROJECTION, null, null, null)
                ?.use { cursor -> cursor.readNumbers(NAME_NUMBER_LIMIT) }
                .orEmpty()
        } catch (denied: SecurityException) {
            // The same degradation as `lookup`, and nothing is cached, so the
            // answer changes the moment the user grants the permission again.
            // Nothing is logged: there is no logger in this module, and the name
            // the user typed is not something to put in a log line anyway
            // (CLAUDE.md).
            emptyList()
        }

    private fun Cursor.readNumbers(limit: Int): List<String> {
        val number = getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
        return buildList {
            while (size < limit && moveToNext()) {
                getString(number)?.let { add(it) }
            }
        }
    }

    /**
     * Every Indian promotional and transactional sender is a DLT header like
     * `AX-HDFCBK-T`. The contacts provider holds phone numbers, so it can never
     * match one, and asking it anyway costs a round trip per sender.
     */
    private fun String.couldBeAPhoneNumber() = any(Char::isDigit)

    /** Null when the lookup was refused, so that the refusal is not cached. */
    @Suppress("SwallowedException")
    private fun queryPhoneLookup(address: String): Cached? = if (!startObserving()) null else queryRegistered(address)

    /** The query itself, once the observer that keeps its answers fresh is in place. */
    @Suppress("SwallowedException")
    private fun queryRegistered(address: String): Cached? =
        try {
            Cached(
                contentResolver
                    .query(lookupUri(address), PROJECTION, null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.toContact() else null },
            )
        } catch (denied: SecurityException) {
            // READ_CONTACTS is asked for after launch, once the role is held (docs/02 §4.3), and can be
            // revoked at any time. There is no logger in this module yet (the
            // one decision docs/06 §1.1 defers to 1.3), and a name we cannot
            // read is not an error the user needs: the row shows the number.
            null
        }

    private fun Cursor.toContact(): Contact? {
        val name = getString(getColumnIndexOrThrow(ContactsContract.PhoneLookup.DISPLAY_NAME)) ?: return null
        return Contact(
            name = name,
            photoUri = getString(getColumnIndexOrThrow(ContactsContract.PhoneLookup.PHOTO_URI)),
            lookupUri = lookupUri(),
        )
    }

    /**
     * A uri that will still find this contact after the provider has moved it
     * (step 1.7c, FR-M17), or null when the row carried nothing to build one
     * from.
     *
     * Read from the same row the name came out of, which is the whole reason
     * `Contact` carries it: opening a contact needs an address for it, and a
     * second query for two columns this one could have served would be another
     * IPC round trip per contact the inbox draws.
     *
     * **`CONTACT_ID` and not `_ID`.** `PhoneLookup` inherits `CONTACT_ID` from
     * `PhoneLookupColumns`, documented as "A reference to the
     * `ContactsContract.Contacts._ID` that this data belongs to", which is
     * exactly the number `Contacts.getLookupUri` wants. What `_ID` means on a
     * `CONTENT_FILTER_URI` row the page never says in as many words -- it labels
     * it "Contact ID" in the join table and promises nothing -- and a lookup uri
     * built on a data row's id would address the wrong contact.
     *
     * `getLookupUri` is given both halves because the documentation asks for
     * both: the key alone is a valid uri, and the trailing id is "an important
     * optimization and is highly recommended".
     *
     * **A missing key is handed to it rather than checked for here**, and that
     * is the mutation run's doing: a `?: return null` on the key survived,
     * because `getLookupUri` is documented as returning null "if unable to
     * construct a valid lookup URI from the provided parameters" and does
     * exactly that for a null or empty one. The guard could not change an
     * answer, so it went rather than gaining a test (docs/06 §1.7c).
     */
    private fun Cursor.lookupUri(): String? =
        ContactsContract.Contacts
            .getLookupUri(
                getLong(getColumnIndexOrThrow(ContactsContract.PhoneLookup.CONTACT_ID)),
                getString(getColumnIndexOrThrow(ContactsContract.PhoneLookup.LOOKUP_KEY)),
            )?.toString()

    /** A cache entry. It exists because a `ConcurrentHashMap` cannot hold nulls, and a miss is worth caching. */
    private class Cached(
        val contact: Contact?,
    )

    private companion object {
        const val TAG = "SmsOrg/Contacts"

        /**
         * Four columns and not two since step 1.7c: what to call the contact,
         * its photo, and the pair that addresses it (`lookupUri`). All four come
         * off one row of a query that was being made anyway.
         */
        val PROJECTION =
            arrayOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_URI,
                ContactsContract.PhoneLookup.LOOKUP_KEY,
                ContactsContract.PhoneLookup.CONTACT_ID,
            )

        val NUMBER_PROJECTION = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER)

        /**
         * How many of one name's numbers a search will look for.
         *
         * Twenty because of what each one costs on the other side: a number
         * becomes a trailing `LIKE` on `address`, which no index can serve, so it
         * is one more string comparison against every row the search already
         * scans -- about a million more comparisons at the 50,000 messages
         * docs/04 §6 budgets for, an order of magnitude under the two `%...%`
         * scans running anyway. It is also past the point where the query is
         * still a name: twenty people whose names contain what was typed means
         * two or three characters were typed.
         *
         * Which twenty is **arbitrary**, and that is worth saying out loud,
         * because it is unlike the message cap. A capped search keeps the newest
         * 200 because it asked the provider for `date DESC`; this URI documents
         * no useful order and says in as many words that it "doesn't sort
         * results based on contacts frequency", and the columns one could sort
         * on are not guaranteed to be there. So a one-letter query finds some of
         * the people it matches rather than all of them (ADR-0010).
         */
        const val NAME_NUMBER_LIMIT = 20

        fun lookupUri(address: String): Uri =
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI
                .buildUpon()
                .appendPath(address)
                .build()

        fun nameFilterUri(name: String): Uri =
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
                .buildUpon()
                .appendPath(name)
                .appendQueryParameter(ContactsContract.CommonDataKinds.Phone.SEARCH_DISPLAY_NAME_KEY, "1")
                .appendQueryParameter(ContactsContract.CommonDataKinds.Phone.SEARCH_PHONE_NUMBER_KEY, "0")
                .build()
    }
}
