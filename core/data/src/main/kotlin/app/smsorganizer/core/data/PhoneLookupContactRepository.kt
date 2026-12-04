package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.model.Contact
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves numbers to contacts through `ContactsContract.PhoneLookup`, with the
 * in-memory cache `02-architecture.md` §3.2 asks for.
 *
 * `PhoneLookup` rather than a query over the phone table because it is the
 * platform's own number matcher: `+91 98765 43210`, `098765 43210` and
 * `9876543210` are one contact to it, and reimplementing that for India would be
 * a bug factory.
 *
 * The cache is not an optimisation to tune later. Every lookup is an IPC round
 * trip into another app's provider, and the inbox resolves a name for every row
 * it draws while a first scan (docs/04 §6) resolves the same few hundred senders
 * over and over.
 */
class PhoneLookupContactRepository(
    private val contentResolver: ContentResolver,
    private val io: CoroutineDispatcher,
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
     */
    private val contactsChanged =
        object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = cache.clear()
        }

    init {
        contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, contactsChanged)
    }

    override suspend fun lookup(address: String): Contact? {
        if (!address.couldBeAPhoneNumber()) return null
        val known = cache[address] ?: withContext(io) { queryPhoneLookup(address) }?.also { cache[address] = it }
        return known?.contact
    }

    /**
     * Every Indian promotional and transactional sender is a DLT header like
     * `AX-HDFCBK-T`. The contacts provider holds phone numbers, so it can never
     * match one, and asking it anyway costs a round trip per sender.
     */
    private fun String.couldBeAPhoneNumber() = any(Char::isDigit)

    /** Null when the lookup was refused, so that the refusal is not cached. */
    @Suppress("SwallowedException")
    private fun queryPhoneLookup(address: String): Cached? =
        try {
            Cached(
                contentResolver
                    .query(lookupUri(address), PROJECTION, null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.toContact() else null },
            )
        } catch (denied: SecurityException) {
            // READ_CONTACTS is granted after the role (docs/02 §5) and can be
            // revoked at any time. There is no logger in this module yet (the
            // one decision docs/06 §1.1 defers to 1.3), and a name we cannot
            // read is not an error the user needs: the row shows the number.
            null
        }

    private fun Cursor.toContact(): Contact? {
        val name = getString(getColumnIndexOrThrow(ContactsContract.PhoneLookup.DISPLAY_NAME)) ?: return null
        return Contact(name = name, photoUri = getString(getColumnIndexOrThrow(ContactsContract.PhoneLookup.PHOTO_URI)))
    }

    /** A cache entry. It exists because a `ConcurrentHashMap` cannot hold nulls, and a miss is worth caching. */
    private class Cached(
        val contact: Contact?,
    )

    private companion object {
        val PROJECTION =
            arrayOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_URI,
            )

        fun lookupUri(address: String): Uri =
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI
                .buildUpon()
                .appendPath(address)
                .build()
    }
}
