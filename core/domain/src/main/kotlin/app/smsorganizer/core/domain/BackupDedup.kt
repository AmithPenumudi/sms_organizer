package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import java.util.Locale

/**
 * The key two messages must share to be one message on import (step 2.7b, ADR-0025): the **address key**, the exact
 * **date**, the exact **body** and the **box**.
 *
 * The address key is the part that needs saying: a phone number is reduced to its last ten digits (so `+919876500000`
 * and `09876500000` are one sender) and **anything else is compared as the exact string, trimmed and case-folded**
 * (a DLT
 * header, a short code, a name), because reducing those to digits would merge unrelated senders.
 */
object BackupDedup {
    /** The address as the key sees it. */
    fun addressKey(address: String): String {
        val compact = address.filterNot { it in SEPARATORS }
        val digits = compact.removePrefix("+")
        val isPhone = digits.length >= MIN_PHONE_DIGITS && digits.all { it in '0'..'9' }
        return if (isPhone) digits.takeLast(KEY_DIGITS) else address.trim().lowercase(Locale.ROOT)
    }

    fun key(sms: ImportedSms): Key = key(sms.address, sms.date, sms.body, sms.box)

    /**
     * What identifies a picture or group message (step 2.7d, ADR-0028 §6): the carrier's `Message-ID` when it has one,
     * and otherwise the date **to the second** (the provider keeps seconds), the set of addresses, the box, the text
     * and the
     * `(content type, name)` of the attachments. **No bytes**: comparing them would mean reading every picture the
     * phone
     * holds on every import. What that can collapse is written in the ADR, and it is not the SMS key's strength.
     */
    class MmsIdentity(
        val messageId: String?,
        val dateMillis: Long,
        val addresses: List<String>,
        val box: Int,
        val text: String,
        val attachments: List<Pair<String, String?>>,
    )

    fun identityOf(mms: ImportedMms): MmsIdentity =
        MmsIdentity(
            messageId = mms.messageId,
            dateMillis = mms.date,
            addresses = mms.addresses.map { it.address },
            box = mms.box,
            text =
                mms.parts
                    .filter {
                        it.contentType == TEXT_PLAIN
                    }.sortedBy { it.sequence }
                    .mapNotNull { it.text }
                    .joinToString("\n"),
            attachments = mms.parts.filterNot { it.isBodyOrLayout() }.map { it.contentType to it.name },
        )

    fun identityOf(mms: ExportableMms): MmsIdentity =
        MmsIdentity(
            messageId = mms.messageId,
            dateMillis = mms.date,
            addresses = mms.addresses.map { it.address },
            box = mms.box,
            text =
                mms.parts
                    .filter {
                        it.contentType == TEXT_PLAIN
                    }.sortedBy { it.sequence }
                    .mapNotNull { it.text }
                    .joinToString("\n"),
            attachments =
                mms.parts.filterNot { it.contentType == TEXT_PLAIN || it.contentType == APPLICATION_SMIL }.map {
                    it.contentType to
                        it.name
                },
        )

    private fun ImportedPart.isBodyOrLayout() = contentType == TEXT_PLAIN || contentType == APPLICATION_SMIL

    fun key(identity: MmsIdentity): Key {
        val canonical =
            if (identity.messageId != null) {
                "M\u0000${identity.messageId}"
            } else {
                val seconds = identity.dateMillis / MILLIS_PER_SECOND
                val addresses =
                    identity.addresses
                        .map(::addressKey)
                        .distinct()
                        .sorted()
                        .joinToString("\u0001")
                val attachments =
                    identity.attachments
                        .map { "${it.first}\u0002${it.second.orEmpty()}" }
                        .sorted()
                        .joinToString(
                            "\u0001",
                        )
                "F\u0000$seconds\u0000$addresses\u0000${identity.box}\u0000${identity.text}\u0000$attachments"
            }
        return Key(hashText(canonical, FIRST_SEED, FIRST_PRIME), hashText(canonical, SECOND_SEED, SECOND_PRIME))
    }

    private fun hashText(
        text: String,
        seed: Long,
        prime: Long,
    ): Long {
        var h = seed
        for (c in text) h = (h xor c.code.toLong()) * prime
        return h
    }

    fun key(message: Message): Key = key(message.address, message.timestamp, message.body, message.box)

    fun key(
        address: String,
        date: Long,
        body: String,
        box: MessageBox,
    ): Key {
        val a = addressKey(address)
        return Key(
            hash(a, date, body, box, FIRST_SEED, FIRST_PRIME),
            hash(a, date, body, box, SECOND_SEED, SECOND_PRIME),
        )
    }

    /** Two independent 64-bit hashes: a match needs both, so a false one loses no message in any realistic inbox. */
    data class Key(
        val first: Long,
        val second: Long,
    )

    @Suppress("LongParameterList")
    private fun hash(
        address: String,
        date: Long,
        body: String,
        box: MessageBox,
        seed: Long,
        prime: Long,
    ): Long {
        var h = seed

        fun mix(value: Long) {
            h = (h xor value) * prime
        }

        for (c in address) mix(c.code.toLong())
        mix(SEPARATOR_FIELD)
        for (shift in 0 until Long.SIZE_BITS step Byte.SIZE_BITS) mix((date ushr shift) and BYTE_MASK)
        mix(SEPARATOR_FIELD)
        mix(box.ordinal.toLong())
        mix(SEPARATOR_FIELD)
        for (c in body) mix(c.code.toLong())
        return h
    }

    private const val TEXT_PLAIN = "text/plain"
    private const val APPLICATION_SMIL = "application/smil"
    private const val MILLIS_PER_SECOND = 1_000L
    private const val MIN_PHONE_DIGITS = 7
    private const val KEY_DIGITS = 10
    private const val SEPARATORS = " -.()"
    private const val BYTE_MASK = 0xFFL
    private const val SEPARATOR_FIELD = 0x1FFFL
    private const val FIRST_SEED = -3750763034362895579L
    private const val FIRST_PRIME = 1099511628211L
    private const val SECOND_SEED = 6364136223846793005L
    private const val SECOND_PRIME = 1442695040888963407L
}

/**
 * A set of [BackupDedup.Key]s in two `LongArray`s with open addressing: **16 bytes a key at full load, about 32 at
 * the load
 * it keeps**, where a `HashSet<Key>` would cost a few hundred. Half a million messages is tens of megabytes.
 */
class KeySet(
    expected: Int = 1_024,
) {
    private var first = LongArray(capacityFor(expected))
    private var second = LongArray(first.size)
    private var used = BooleanArray(first.size)

    var size = 0
        private set

    operator fun contains(key: BackupDedup.Key): Boolean = slotOf(key, first, second, used).let { used[it] }

    /** True when the key was not there. */
    fun add(key: BackupDedup.Key): Boolean {
        val slot = slotOf(key, first, second, used)
        if (used[slot]) return false
        first[slot] = key.first
        second[slot] = key.second
        used[slot] = true
        size++
        if (size * 2 > first.size) grow()
        return true
    }

    private fun grow() {
        val oldFirst = first
        val oldSecond = second
        val oldUsed = used
        first = LongArray(oldFirst.size * 2)
        second = LongArray(first.size)
        used = BooleanArray(first.size)
        for (i in oldFirst.indices) {
            if (!oldUsed[i]) continue
            val slot = slotOf(BackupDedup.Key(oldFirst[i], oldSecond[i]), first, second, used)
            first[slot] = oldFirst[i]
            second[slot] = oldSecond[i]
            used[slot] = true
        }
    }

    private fun slotOf(
        key: BackupDedup.Key,
        keys1: LongArray,
        keys2: LongArray,
        taken: BooleanArray,
    ): Int {
        var slot = (key.first xor (key.first ushr SPREAD)).toInt() and (keys1.size - 1)
        while (taken[slot] && !(keys1[slot] == key.first && keys2[slot] == key.second)) {
            slot = (slot + 1) and (keys1.size - 1)
        }
        return slot
    }

    private fun capacityFor(expected: Int): Int {
        var capacity = MIN_CAPACITY
        while (capacity < expected * 2) capacity *= 2
        return capacity
    }

    private companion object {
        const val MIN_CAPACITY = 16
        const val SPREAD = 32
    }
}
