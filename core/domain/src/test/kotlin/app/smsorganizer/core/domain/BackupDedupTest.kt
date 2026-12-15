package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The de-duplication key (step 2.7b, ADR-0025). **The rule for an address that is not a phone number is the one this
 * file exists to pin**: a DLT header has no ten digits to take, and a short code has fewer than ten.
 */
class BackupDedupTest {
    private fun key(
        address: String = "+919876500000",
        date: Long = 1_000,
        body: String = "hello",
        box: MessageBox = MessageBox.INBOX,
    ) = BackupDedup.key(address, date, body, box)

    // ---- phone numbers are one sender however they are written ----

    @Test
    fun `a number written four ways is one sender`() {
        val formats =
            listOf("+919876500000", "09876500000", "98765 00000", "+91 98765-00000", "(98765) 00000", "919876500000")
        assertThat(formats.map { BackupDedup.addressKey(it) }.toSet()).containsExactly("9876500000")
    }

    @Test
    fun `two different numbers are two senders`() {
        assertThat(BackupDedup.addressKey("+919876500000")).isNotEqualTo(BackupDedup.addressKey("+919876500001"))
    }

    @Test
    fun `seven digits is a number and fewer is not`() {
        assertThat(BackupDedup.addressKey("1234567")).isEqualTo("1234567")
        assertThat(BackupDedup.addressKey("+1234567")).isEqualTo("1234567")
        // Six digits: a short code, compared as written.
        assertThat(BackupDedup.addressKey("123456")).isEqualTo("123456")
        // Seven digits with a leading zero is a number, and its key keeps all seven.
        assertThat(BackupDedup.addressKey("0123456")).isEqualTo("0123456")
        assertThat(BackupDedup.addressKey("0123456")).isNotEqualTo(BackupDedup.addressKey("123456"))
    }

    /** Both sides of the line: six digits are compared as written, **separators included**; seven go through the
     * number key. */
    @Test
    fun `the threshold is seven digits, tested on both sides with separators that only a number ignores`() {
        assertThat(BackupDedup.addressKey("12 34 56")).isEqualTo("12 34 56")
        assertThat(BackupDedup.addressKey("12 34 56")).isNotEqualTo(BackupDedup.addressKey("123456"))
        assertThat(BackupDedup.addressKey("123 45 67")).isEqualTo(BackupDedup.addressKey("1234567"))
        assertThat(BackupDedup.addressKey("123-45-67")).isEqualTo("1234567")
    }

    // ---- anything else is the exact string ----

    @Test
    fun `a brand sender is compared as written, trimmed and case-folded`() {
        assertThat(BackupDedup.addressKey("VM-HDFCBK")).isEqualTo("vm-hdfcbk")
        assertThat(BackupDedup.addressKey("  vm-hdfcbk ")).isEqualTo("vm-hdfcbk")
        assertThat(BackupDedup.addressKey("AX-HDFCBK-T")).isEqualTo("ax-hdfcbk-t")
    }

    @Test
    fun `two brand senders with no digits at all are not one sender`() {
        assertThat(BackupDedup.addressKey("VM-HDFCBK")).isNotEqualTo(BackupDedup.addressKey("AX-HDFCBK"))
        assertThat(BackupDedup.addressKey("VM-HDFCBK")).isNotEqualTo(BackupDedup.addressKey("VM-ICICIB"))
    }

    @Test
    fun `a short code is its own string, not a number with leading zeros stripped or added`() {
        assertThat(BackupDedup.addressKey("56161")).isEqualTo("56161")
        assertThat(BackupDedup.addressKey("056161")).isEqualTo("056161")
        assertThat(BackupDedup.addressKey("56161")).isNotEqualTo(BackupDedup.addressKey("056161"))
    }

    @Test
    fun `an address with letters and digits is not reduced to the digits`() {
        assertThat(BackupDedup.addressKey("AX-1234567")).isEqualTo("ax-1234567")
        assertThat(BackupDedup.addressKey("AX-1234567")).isNotEqualTo(BackupDedup.addressKey("VM-1234567"))
    }

    @Test
    fun `a name is a name`() {
        assertThat(BackupDedup.addressKey("Mom")).isEqualTo("mom")
        assertThat(BackupDedup.addressKey("MOM")).isEqualTo(BackupDedup.addressKey("mom"))
    }

    @Test
    fun `a plus sign alone or with letters is not a number`() {
        assertThat(BackupDedup.addressKey("+")).isEqualTo("+")
        assertThat(BackupDedup.addressKey("+91ABCDEFGH")).isEqualTo("+91abcdefgh")
    }

    // ---- the whole key ----

    @Test
    fun `everything the same is the same key`() {
        assertThat(key()).isEqualTo(key())
    }

    @Test
    fun `a number written two ways with the same date, body and box is the same message`() {
        assertThat(key(address = "+919876500000")).isEqualTo(key(address = "09876500000"))
    }

    @Test
    fun `a millisecond of difference in the date is a different message`() {
        assertThat(key(date = 1_000)).isNotEqualTo(key(date = 1_001))
    }

    @Test
    fun `a character of difference in the body is a different message`() {
        assertThat(key(body = "hello")).isNotEqualTo(key(body = "hellp"))
        assertThat(key(body = "hello")).isNotEqualTo(key(body = "hello "))
        assertThat(key(body = "hello")).isNotEqualTo(key(body = "Hello"))
    }

    @Test
    fun `the same text received and sent are two messages`() {
        assertThat(key(box = MessageBox.INBOX)).isNotEqualTo(key(box = MessageBox.SENT))
        for (a in MessageBox.entries) {
            for (b in MessageBox.entries) {
                if (a != b) assertThat(key(box = a)).isNotEqualTo(key(box = b))
            }
        }
    }

    @Test
    fun `a different sender with the same date and text is a different message`() {
        assertThat(key(address = "+919876500000")).isNotEqualTo(key(address = "+919876500001"))
        assertThat(key(address = "VM-HDFCBK")).isNotEqualTo(key(address = "AX-HDFCBK"))
    }

    @Test
    fun `fields are not run together`() {
        // "ab" + "c" must not equal "a" + "bc" across the address/body boundary.
        assertThat(key(address = "ab", body = "c")).isNotEqualTo(key(address = "a", body = "bc"))
        assertThat(key(date = 12, body = "3")).isNotEqualTo(key(date = 1, body = "23"))
    }

    @Test
    fun `a file message and a provider message with the same content have the same key`() {
        val file = ImportedSms("+919876500000", "hello", 1_000, null, MessageBox.INBOX, isRead = true)
        val stored = Message(7, 1, "09876500000", "hello", 1_000, box = MessageBox.INBOX, isRead = false)

        assertThat(BackupDedup.key(file)).isEqualTo(BackupDedup.key(stored))
    }

    @Test
    fun `the two hashes are independent, so one agreeing is not a match`() {
        val a = key(body = "one")
        val b = key(body = "two")
        assertThat(a.first).isNotEqualTo(b.first)
        assertThat(a.second).isNotEqualTo(b.second)
        assertThat(a.first).isNotEqualTo(a.second)
    }

    // ---- the set ----

    @Test
    fun `a key is found once added, and not before`() {
        val set = KeySet()
        val k = key()
        assertThat(k in set).isFalse()
        assertThat(set.add(k)).isTrue()
        assertThat(k in set).isTrue()
        assertThat(set.size).isEqualTo(1)
    }

    @Test
    fun `adding a key that is there says so and does not grow the set`() {
        val set = KeySet()
        set.add(key())
        assertThat(set.add(key())).isFalse()
        assertThat(set.size).isEqualTo(1)
    }

    @Test
    fun `a key whose first hash agrees but whose second does not is a different key`() {
        val set = KeySet()
        set.add(BackupDedup.Key(5, 1))
        assertThat(BackupDedup.Key(5, 2) in set).isFalse()
        assertThat(set.add(BackupDedup.Key(5, 2))).isTrue()
        assertThat(BackupDedup.Key(5, 1) in set).isTrue()
        assertThat(set.size).isEqualTo(2)
    }

    @Test
    fun `a hundred thousand keys are all found after the table has grown several times`() {
        val set = KeySet(expected = 16)
        for (i in 0 until 100_000) set.add(key(date = i.toLong(), body = "message $i"))

        assertThat(set.size).isEqualTo(100_000)
        for (i in 0 until 100_000 step 97) assertThat(key(date = i.toLong(), body = "message $i") in set).isTrue()
        assertThat(key(date = 100_000, body = "message 100000") in set).isFalse()
    }

    @Test
    fun `keys that collide on the first slot are all kept`() {
        val set = KeySet(expected = 16)
        // Same low bits of `first`, so they probe the same slot.
        val keys = (0 until 20).map { BackupDedup.Key(it.toLong() shl 40, it.toLong()) }
        keys.forEach { assertThat(set.add(it)).isTrue() }
        keys.forEach { assertThat(it in set).isTrue() }
    }
}
