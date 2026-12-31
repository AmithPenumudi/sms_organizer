package app.smsorganizer.core.data

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import java.io.File

/**
 * A stand-in for the system Telephony provider, serving rows this test put there.
 *
 * Robolectric has no Telephony provider, and a fake *repository* would test
 * nothing worth testing: the whole job of [TelephonyMessageRepository] is column
 * names, cursor handling and the two date units, so the test has to go through a
 * real `ContentResolver` and a real `Cursor` to touch any of it. The rows are
 * synthetic (CLAUDE.md), and the column list is the one `04-data-storage.md` §2
 * says we use.
 *
 * It evaluates `selection` rather than ignoring it, and assigns `_id` and
 * `thread_id` on insert rather than letting the caller choose them, because both
 * are things the repository must get right and a lenient fake would pass either
 * way.
 */
class FakeTelephonyProvider : ContentProvider() {
    /** Rows keyed by column name, in the order the provider should return them. */
    var conversations: List<Map<String, Any?>> = emptyList()
    var messages: List<Map<String, Any?>> = emptyList()

    /**
     * The three MMS tables, which are three tables and not one for the reason
     * `04-data-storage.md` §2 gives: `content://mms` holds the message, its text
     * and attachments live in `content://mms/part`, and who it is from or to in
     * `content://mms/{id}/addr`. A fake that served the body from the message row
     * would hide the whole shape of the thing being read.
     */
    var mmsMessages: List<Map<String, Any?>> = emptyList()
    var mmsParts: List<Map<String, Any?>> = emptyList()
    var mmsAddresses: List<Map<String, Any?>> = emptyList()

    /** The `canonical-addresses` table: recipient id to address. */
    var canonicalAddresses: Map<Long, String> = emptyMap()

    /**
     * Every `query` this provider has served, as it was asked.
     *
     * The `sortOrder` is recorded rather than honoured: putting rows in order is
     * SQLite's job, and a fake that sorted them would be testing SQLite rather
     * than this app. What this app decides is the clause it asks for -- and a
     * read that caps itself at the first N rows of a cursor is only reading the
     * newest N because of that clause, so the clause is the thing worth
     * asserting on (step 1.6a).
     */
    val queries = mutableListOf<Query>()

    /** Runs at the start of every query, before it is answered: lets a test make a change land **during** a read. */
    var onQuery: (() -> Unit)? = null

    /**
     * Thrown by any read of **one thread's messages** (a selection naming `thread_id`) and by nothing else, so the
     * conversation list
     * still answers while the preview derived from the newest message cannot (the inbox must still draw, docs/04 §2).
     */
    var failThreadMessageReads: Throwable? = null

    /** Refuses any selection holding a sub-select, as a real phone's provider did (docs/07 row 2.8j-a). */
    var refuseSubSelects = false

    /**
     * Authorities whose sub-select comes back with **no rows and no error**, the other thing the same phone did
     * (`content://sms`, docs/07 row 2.8j-a). Checked before [refuseSubSelects], so both together are that phone's
     * shape.
     */
    var emptySubSelectsFor: Set<String> = emptySet()

    /** Authorities whose sub-select gets no cursor at all, what AOSP's `SmsProvider` does to a restricted caller. */
    var noCursorSubSelectsFor: Set<String> = emptySet()

    data class Query(
        val uri: Uri,
        val selection: String?,
        val sortOrder: String?,
        val projection: List<String> = emptyList(),
    )

    /** Every query's uri, in order, so a test can count re-queries. */
    val queriedUris: List<Uri> get() = queries.map { it.uri }

    /** Every `insert`, as (uri, values). */
    val inserts = mutableListOf<Pair<Uri, ContentValues>>()

    /**
     * The recipient sets `Telephony.Threads.getOrCreateThreadId` has been asked
     * about, in order. Which addresses an MMS is threaded on is a decision with
     * consequences -- a one-to-one message must land in the same conversation as
     * the SMS from that number -- and the arguments are the only place it shows.
     */
    val threadIdRequests = mutableListOf<List<String>>()

    /**
     * Makes every insert return null, the way the real provider does when it
     * rejects a row. There is no way to provoke that from the outside, and the
     * caller's behaviour when it happens is worth a test of its own.
     */
    var refuseInserts = false

    /** Makes the insert of a part throw, as a provider that stops answering in the middle of a message does. */
    var failPartInserts = false

    /** Every `update`, as (uri, values, selection, args). */
    val updates = mutableListOf<Update>()

    data class Update(
        val uri: Uri,
        val values: ContentValues,
        val selection: String?,
        val args: List<String>,
    )

    /** Every `delete`, as (uri, selection, args). */
    val deletes = mutableListOf<Delete>()

    data class Delete(
        val uri: Uri,
        val selection: String?,
        val args: List<String>,
    )

    /** How many times the `canonical-addresses` table has been read. */
    fun canonicalAddressReads() = queriedUris.count { it.pathSegments.firstOrNull() == "canonical-addresses" }

    /** How many times the conversation list itself has been read. */
    fun conversationReads() = queriedUris.count { it.pathSegments.firstOrNull() == "conversations" }

    /** How many times the part table has been read, which is the N+1 guard. */
    fun partReads() = queriedUris.count { it.pathSegments == listOf("part") }

    /** How many times an addr table has been read -- one per message, by design. */
    fun addressReads() = queriedUris.count { it.pathSegments.lastOrNull() == "addr" }

    /** Set to make every query answer null, as a provider does that cannot serve it. */
    var returnsNoCursor = false

    override fun onCreate(): Boolean = true

    /**
     * Gives this provider the context and the authorities a real one is attached
     * with, which only the *write* of a part's bytes needs.
     *
     * `ContentResolver.openOutputStream` is the one call that does not go
     * straight to the provider: it goes through `ContentProvider.Transport`,
     * which checks the uri against the authorities the provider was declared
     * with and the user its context belongs to. Registered with the shadow
     * alone, a provider has neither, and the write fails with a
     * `SecurityException` about an authority of `null`.
     *
     * Three authorities, semicolon-separated the way a manifest declares several
     * on one provider, because this fake stands in for all three tables.
     */
    fun attachTo(context: Context) {
        attachInfo(context, ProviderInfo().apply { authority = AUTHORITIES })
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        onQuery?.invoke()
        queries +=
            Query(uri = uri, selection = selection, sortOrder = sortOrder, projection = projection?.toList().orEmpty())
        failThreadMessageReads?.let { failure ->
            if (selection?.contains(Telephony.Sms.THREAD_ID) ==
                true
            ) {
                throw failure
            }
        }
        val subSelect = selection?.contains("SELECT") == true
        val emptied = subSelect && uri.authority in emptySubSelectsFor
        val noCursor = subSelect && uri.authority in noCursorSubSelectsFor
        require(emptied || noCursor || !subSelect || !refuseSubSelects) { "SELECT token not allowed in query" }
        // A provider that cannot serve a query answers null; reconcile must not read it as "no rows" (ADR-0019).
        if (returnsNoCursor || noCursor) return null
        return when {
            emptied -> {
                MatrixCursor(projection.orEmpty())
            }

            uri.pathSegments.firstOrNull() == THREAD_ID_PATH -> {
                threadIdCursor(uri)
            }

            uri.authority == MMS_AUTHORITY -> {
                mmsCursor(uri, projection, selection, selectionArgs)
            }

            else -> {
                smsCursor(uri, projection, selection, selectionArgs)
            }
        }
    }

    /** `content://sms`, `content://mms-sms/conversations` and the address table. */
    private fun smsCursor(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Cursor {
        val rows =
            when (uri.pathSegments.firstOrNull()) {
                "conversations" -> {
                    conversations
                }

                "canonical-addresses" -> {
                    canonicalAddresses.map { (id, address) ->
                        mapOf(CANONICAL_ID to id, CANONICAL_ADDRESS to address)
                    }
                }

                else -> {
                    messages.withIdFrom(uri).matching(selection, selectionArgs)
                }
            }
        return rows.asCursor(projection)
    }

    /**
     * `content://mms-sms/threadID?recipient=...`, which is what
     * `Telephony.Threads.getOrCreateThreadId` queries -- and the only way an MMS
     * gets a `thread_id` at all, since the message row carries no address for
     * the provider to thread on.
     *
     * Ids come out of the same table the SMS insert uses, so a message threaded
     * on one address lands in that address's existing conversation. A fake that
     * minted a fresh id here would hide the one failure that matters: a photo
     * from a number the user has texted before appearing in a thread of its own.
     */
    private fun threadIdCursor(uri: Uri): Cursor {
        val recipients = uri.getQueryParameters(RECIPIENT_PARAMETER)
        threadIdRequests += recipients
        val key = recipients.sorted().joinToString(separator = ",")
        return MatrixCursor(arrayOf(Telephony.Sms._ID)).apply {
            addRow(arrayOf<Any?>(threadIds.getOrPut(key) { FIRST_THREAD_ID + threadIds.size }))
        }
    }

    /**
     * `content://mms` and the two tables hanging off it.
     *
     * The addr table is addressed per message (`content://mms/{id}/addr`), which
     * is what the real provider offers, so the id comes out of the path rather
     * than out of a selection.
     */
    private fun mmsCursor(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Cursor {
        val rows =
            when {
                uri.pathSegments == listOf("part") -> {
                    mmsParts.matching(selection, selectionArgs)
                }

                uri.pathSegments.lastOrNull() == "addr" -> {
                    val messageId = uri.pathSegments.first().toLong()
                    mmsAddresses.filter { row -> (row[Telephony.Mms.Addr.MSG_ID] as? Long) == messageId }
                }

                else -> {
                    mmsMessages.withIdFrom(uri).matching(selection, selectionArgs)
                }
            }
        return rows.asCursor(projection)
    }

    /**
     * Assigns `_id` and `thread_id`, the way the real provider does, and defaults
     * `type` from the URI the row was inserted under.
     *
     * One thread per address, which is what the provider does for a one-to-one
     * SMS conversation. Threads are minted in insert order from
     * [FIRST_THREAD_ID], so a test can predict them without the hash of an
     * address appearing in an assertion.
     */
    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? {
        values?.let { inserts += uri to ContentValues(it) }
        // One exit for both, because detekt allows a function two and the row
        // below needs one of them.
        if (values == null || refuseInserts) return null
        if (failPartInserts && uri.pathSegments.lastOrNull() == PART_PATH) error("the provider stopped answering")
        return if (uri.authority == MMS_AUTHORITY) insertMms(uri, values) else insertSms(uri, values)
    }

    private fun insertSms(
        uri: Uri,
        values: ContentValues,
    ): Uri {
        val address = values.getAsString(Telephony.Sms.ADDRESS).orEmpty()
        val id = nextRowId++
        val row =
            buildMap<String, Any?> {
                putAll(values.asRow())
                put(Telephony.Sms._ID, id)
                put(Telephony.Sms.THREAD_ID, threadIds.getOrPut(address) { FIRST_THREAD_ID + threadIds.size })
                if (!containsKey(Telephony.Sms.TYPE)) {
                    put(Telephony.Sms.TYPE, typeFor(uri))
                }
            }
        messages = messages + row
        return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
    }

    /**
     * The three MMS tables, each addressed on insert the way the real provider
     * addresses it: the message under `content://mms`, its parts under
     * `content://mms/{id}/part` and its addresses under `content://mms/{id}/addr`.
     *
     * `mid` and `msg_id` are taken from the **path** and not from the values,
     * because that is where the provider takes them from -- a caller that put
     * the message id in the values instead would write a part belonging to no
     * message, and this fake has to be able to fail that way too.
     *
     * No `thread_id` is assigned here, unlike [insertSms]: an MMS row carries no
     * address, so there is nothing to thread it on and the caller has to have
     * asked [threadIdCursor] first.
     */
    private fun insertMms(
        uri: Uri,
        values: ContentValues,
    ): Uri {
        val id = nextRowId++
        val parent = uri.pathSegments.firstOrNull()?.toLongOrNull()
        return when (uri.pathSegments.lastOrNull()) {
            PART_PATH -> {
                mmsParts = mmsParts + values.row(id, Telephony.Mms.Part.MSG_ID to parent)
                ContentUris.withAppendedId(partUri(), id)
            }

            ADDR_PATH -> {
                mmsAddresses = mmsAddresses + values.row(id, Telephony.Mms.Addr.MSG_ID to parent)
                ContentUris.withAppendedId(uri, id)
            }

            else -> {
                mmsMessages = mmsMessages + values.row(id)
                ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
            }
        }
    }

    /**
     * A part's bytes on their way in.
     *
     * The provider keeps a text part's content in a column and everything else
     * in a file, which `ContentResolver.openOutputStream` is the only way to
     * write -- so this has to be a real `ParcelFileDescriptor` over a real file,
     * and [partData] reads it back. Without it an image part would be a row with
     * no content and every assertion about the bytes would pass vacuously.
     */
    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        val id = uri.lastPathSegment?.toLongOrNull() ?: error("FakeTelephonyProvider: no part id in $uri")
        val file = partFiles.getOrPut(id) { File.createTempFile("fake-mms-part-", null).apply { deleteOnExit() } }
        val flags =
            if ("w" in mode) {
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
        return ParcelFileDescriptor.open(file, flags)
    }

    /** What was written to `content://mms/part/{partId}`, or null if nothing was. */
    fun partData(partId: Long): ByteArray? = partFiles[partId]?.readBytes()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        val provided = values ?: return 0
        updates += Update(uri, ContentValues(provided), selection, selectionArgs?.toList().orEmpty())
        val changes = provided.keySet().associateWith { key -> provided.get(key) }
        // By index, not by value: two rows of a conversation can be equal maps,
        // and updating "every row equal to this one" is not what a WHERE does.
        return if (uri.authority == MMS_AUTHORITY) {
            val wanted = mmsMessages.indicesMatching(selection, selectionArgs).toSet()
            mmsMessages = mmsMessages.mapIndexed { index, row -> if (index in wanted) row + changes else row }
            wanted.size
        } else {
            val wanted = messages.indicesMatching(selection, selectionArgs).toSet()
            messages = messages.mapIndexed { index, row -> if (index in wanted) row + changes else row }
            wanted.size
        }
    }

    override fun getType(uri: Uri): String? = null

    /**
     * Removes the rows a selection names, and the parts and addresses of any MMS
     * among them -- which is what the real provider does, and what makes a
     * delete of the wrong row show up as missing content rather than as a row
     * that is merely absent (step 1.5d-i).
     *
     * By index and not by value, for the reason [update] is: two rows can be
     * equal maps, and "delete every row equal to this one" is not a WHERE.
     */
    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        deletes += Delete(uri, selection, selectionArgs?.toList().orEmpty())
        if (uri.authority != MMS_AUTHORITY) {
            val wanted = messages.indicesMatching(selection, selectionArgs).toSet()
            messages = messages.filterIndexed { index, _ -> index !in wanted }
            return wanted.size
        }

        val wanted = mmsMessages.indicesMatching(selection, selectionArgs).toSet()
        val gone = wanted.mapNotNull { index -> mmsMessages[index][Telephony.Mms._ID] as? Long }.toSet()
        mmsMessages = mmsMessages.filterIndexed { index, _ -> index !in wanted }
        mmsParts = mmsParts.filterNot { row -> (row[Telephony.Mms.Part.MSG_ID] as? Long) in gone }
        mmsAddresses = mmsAddresses.filterNot { row -> (row[Telephony.Mms.Addr.MSG_ID] as? Long) in gone }
        return wanted.size
    }

    /** `content://sms/7` addresses one row; `content://sms` and `content://sms/inbox` do not. */
    private fun List<Map<String, Any?>>.withIdFrom(uri: Uri): List<Map<String, Any?>> {
        val id = uri.lastPathSegment?.toLongOrNull() ?: return this
        return filter { row -> (row[Telephony.Sms._ID] as? Long) == id }
    }

    /**
     * Evaluates a `column <op> ?` selection, ANDed, against each row.
     *
     * Deliberately narrow: anything else throws rather than quietly matching
     * everything, because a selection this fake cannot read is a selection the
     * test is no longer checking. Widen it when a real query needs it.
     */
    private fun List<Map<String, Any?>>.matching(
        selection: String?,
        selectionArgs: Array<out String>?,
    ): List<Map<String, Any?>> =
        if (selection != null && NEWEST_PER_THREAD.matches(selection)) {
            newestPerThread(selectionArgs.orEmpty().map { it.toLong() }.toSet())
        } else {
            indicesMatching(selection, selectionArgs).map { this[it] }
        }

    /**
     * The one sub-select this fake reads: the newest row **by date** of each named thread (the first, on a tie). It is
     * the Kotlin counterpart of what SQLite does with the selection, and `SqliteTelephonyProvider`'s tests are what
     * keep the
     * two in agreement: this fake alone cannot say that the SQL means this.
     */
    private fun List<Map<String, Any?>>.newestPerThread(threads: Set<Long>): List<Map<String, Any?>> =
        filter { (it[Telephony.Sms.THREAD_ID] as? Long) in threads }
            .groupBy { it[Telephony.Sms.THREAD_ID] as Long }
            .values
            .map { rows -> rows.maxWithOrNull(compareBy { it[Telephony.Sms.DATE] as Long })!! }

    private fun List<Map<String, Any?>>.indicesMatching(
        selection: String?,
        selectionArgs: Array<out String>?,
    ): List<Int> {
        if (selection.isNullOrBlank()) return indices.toList()
        val alternatives = selection.conditions(selectionArgs?.toList().orEmpty())
        return indices.filter { index ->
            alternatives.any { clauses -> clauses.all { clause -> clause.holdsFor(this[index]) } }
        }
    }

    /**
     * Parses `column <op> ?`, `column LIKE ? ESCAPE 'x'` and `column IN (?, ?)`,
     * ANDed within a group and ORed between groups, consuming the arguments left
     * to right.
     *
     * By position and not by clause index, because `IN` takes as many arguments
     * as it has placeholders -- which is what step 1.5a's one-query read of the
     * MMS part table sends.
     *
     * `OR` binds loosest, as it does in SQL, and there are no parentheses to
     * read: every selection this app sends is either all `AND` or all `OR`
     * (docs/04 §7), and a mixed one written without brackets would be ambiguous
     * to a reader long before it was ambiguous to this parser.
     *
     * Deliberately narrow: anything else throws rather than quietly matching
     * everything, because a selection this fake cannot read is a selection the
     * test is no longer checking. Widen it when a real query needs it.
     */
    private fun String.conditions(args: List<String>): List<List<Clause>> {
        val remaining = args.toMutableList()
        return split(" OR ").map { group ->
            group.split(" AND ").map { raw -> raw.trim().asClause(remaining) }
        }
    }

    /** One clause, taking the arguments it needs off the front of [remaining]. */
    private fun String.asClause(remaining: MutableList<String>): Clause {
        val escape = ESCAPE_CLAUSE.find(this)
        val clause = (escape?.let { removeRange(it.range) } ?: this).trim()
        val inList = IN_CLAUSE.matchEntire(clause)
        val like = if (inList == null) LIKE_CLAUSE.matchEntire(clause) else null
        val match =
            inList ?: like ?: CLAUSE.matchEntire(clause)
                ?: error("FakeTelephonyProvider cannot evaluate '$clause' in: $this")
        val wanted = inList?.groupValues?.get(2)?.count { it == '?' } ?: 1
        if (remaining.size < wanted) {
            error("FakeTelephonyProvider: selection has more placeholders than arguments: $this")
        }
        return Clause(
            column = match.groupValues[1],
            operator =
                when {
                    inList != null -> "IN"
                    like != null -> "LIKE"
                    else -> match.groupValues[2]
                },
            arguments = List(wanted) { remaining.removeAt(0) },
            escape = escape?.groupValues?.get(1)?.single(),
        )
    }

    private data class Clause(
        val column: String,
        val operator: String,
        val arguments: List<String>,
        val escape: Char? = null,
    )

    private fun Clause.holdsFor(row: Map<String, Any?>): Boolean =
        when (operator) {
            "IN" -> arguments.any { argument -> row[column]?.satisfies("=", argument) == true }

            // `NULL LIKE x` is NULL in SQLite, and NULL is not true: a message
            // with no body is not a message whose body matched.
            "LIKE" -> row[column]?.toString()?.matches(likeRegex(arguments.single(), escape)) == true

            else -> row[column]?.satisfies(operator, arguments.single()) == true
        }

    /**
     * SQLite's `LIKE`, as a regex: `%` stands for any run of characters, `_` for
     * exactly one, [escape] makes the character after it literal, and the match
     * is case-insensitive -- which is `LIKE`'s own rule for ASCII, and why
     * `IGNORE_CASE` is right here where a locale-aware fold would not be.
     *
     * `DOT_MATCHES_ALL` because `%` in SQL spans newlines, and a message with a
     * line break in it is an ordinary message.
     */
    private fun likeRegex(
        pattern: String,
        escape: Char?,
    ): Regex {
        val expression = StringBuilder()
        var index = 0
        while (index < pattern.length) {
            val character = pattern[index]
            when {
                character == escape && index + 1 < pattern.length -> {
                    expression.append(Regex.escape(pattern[index + 1].toString()))
                    index += 2
                }

                character == '%' -> {
                    expression.append(".*")
                    index++
                }

                character == '_' -> {
                    expression.append(".")
                    index++
                }

                else -> {
                    expression.append(Regex.escape(character.toString()))
                    index++
                }
            }
        }
        return Regex(expression.toString(), setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }

    /**
     * SQL: a comparison with NULL is NULL, and NULL is not true, so `body != ''` does not match a row whose body is
     * NULL. The callers
     * read the column with `?.` and treat a missing value as not matching: the fake used to say a NULL differed from
     * `''`, which would
     * have made a test of a "spare rows with no text" rule pass for the wrong rows.
     */
    private fun Any.satisfies(
        operator: String,
        argument: String,
    ): Boolean {
        val mine = (this as? Number)?.toLong() ?: this.toString().toLongOrNull()
        val theirs = argument.toLongOrNull()
        if (mine == null || theirs == null) {
            // Not a number on at least one side, so only equality is meaningful.
            return when (operator) {
                "=" -> this.toString() == argument
                "!=" -> this.toString() != argument
                else -> false
            }
        }
        return when (operator) {
            "=" -> mine == theirs
            "!=" -> mine != theirs
            ">=" -> mine >= theirs
            "<=" -> mine <= theirs
            ">" -> mine > theirs
            "<" -> mine < theirs
            else -> error("FakeTelephonyProvider cannot evaluate operator '$operator'")
        }
    }

    private fun List<Map<String, Any?>>.asCursor(projection: Array<out String>?): Cursor {
        val columns = projection ?: firstOrNull()?.keys?.toTypedArray() ?: emptyArray()
        return MatrixCursor(columns).apply {
            forEach { row -> addRow(columns.map { row[it] }) }
        }
    }

    private fun ContentValues.asRow(): Map<String, Any?> = keySet().associateWith { key -> get(key) }

    /** The values as a row, with its `_id` and any id the URI's path supplied. */
    private fun ContentValues.row(
        id: Long,
        parent: Pair<String, Long?>? = null,
    ): Map<String, Any?> = asRow() + mapOf(Telephony.Mms._ID to id) + listOfNotNull(parent)

    private var nextRowId = FIRST_ROW_ID
    private val threadIds = mutableMapOf<String, Long>()
    private val partFiles = mutableMapOf<Long, File>()

    private companion object {
        /** `content://mms`, as against `content://sms` and `content://mms-sms`. */
        const val MMS_AUTHORITY = "mms"

        /** As a manifest declares several authorities on one provider. */
        const val AUTHORITIES = "sms;mms;mms-sms"

        const val PART_PATH = "part"
        const val ADDR_PATH = "addr"

        /** `content://mms-sms/threadID`, under the `mms-sms` authority. */
        const val THREAD_ID_PATH = "threadID"

        private val NEWEST_PER_THREAD =
            Regex(
                """_id IN \(SELECT _id FROM \(SELECT _id, MAX\(date\) FROM (?:sms|pdu) """ +
                    """WHERE thread_id IN \([?,]+\) GROUP BY thread_id\)\)""",
            )
        const val RECIPIENT_PARAMETER = "recipient"

        /** `content://mms/part`, built the way the data source builds it. */
        fun partUri(): Uri =
            Telephony.Mms.CONTENT_URI
                .buildUpon()
                .appendPath(PART_PATH)
                .build()

        const val CANONICAL_ID = "_id"
        const val CANONICAL_ADDRESS = "address"

        /** Not 1, so a test cannot pass by confusing an id with a thread id. */
        const val FIRST_ROW_ID = 100L
        const val FIRST_THREAD_ID = 500L

        // `!=` first, or the `=` alternative would match its tail and leave a
        // stray `!` on the column name. Step 1.4c needed it: a success is
        // written with `AND type != ?` so it cannot overwrite a failure.
        val CLAUSE = Regex("""(\w+)\s*(!=|>=|<=|=|>|<)\s*\?""")

        /** `mid IN (?,?,?)`: the MMS part table, read for a whole thread at once. */
        val IN_CLAUSE = Regex("""(\w+)\s+IN\s*\((\s*\?(?:\s*,\s*\?)*\s*)\)""")

        /** `body LIKE ?`: the search (step 1.6a), with its `ESCAPE` already off. */
        val LIKE_CLAUSE = Regex("""(\w+)\s+LIKE\s+\?""")

        /**
         * The `ESCAPE 'x'` a `LIKE` has to carry for a `%` the user typed to be a
         * `%` rather than "anything" (docs/04 §7).
         */
        val ESCAPE_CLAUSE = Regex("""\s+ESCAPE\s+'(.)'""")

        /**
         * `content://sms/outbox` has one path segment, not two: this read
         * `getOrNull(1)` until step 1.4, so every insert defaulted to the inbox
         * and the `sent` branch below had never once matched.
         */
        fun typeFor(uri: Uri): Int =
            when (uri.pathSegments.firstOrNull()) {
                "sent" -> Telephony.Sms.MESSAGE_TYPE_SENT
                "outbox" -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
                "queued" -> Telephony.Sms.MESSAGE_TYPE_QUEUED
                else -> Telephony.Sms.MESSAGE_TYPE_INBOX
            }
    }
}
