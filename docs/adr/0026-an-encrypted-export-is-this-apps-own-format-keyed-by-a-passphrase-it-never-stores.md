# 0026. An encrypted export is this app's own format, keyed by a passphrase the app never stores
Date: 2026-12-15 · Status: Accepted

## Context
FR-B4 promises that a plain export warns before it is written and that a passphrase-encrypted export is offered instead.
ADR-0005 settled that the plain file is SMS Backup & Restore's XML and that an encrypted file is **this app's own
format, which SMS Backup & Restore cannot read**. Step 2.7c builds it. What needs deciding is the construction, what the
passphrase must be, what the app can and cannot tell a user who gets it wrong, and what the app holds in memory.

**What was run, not read** (a scratch JVM test, deleted; the result is in the 2.7c PR): `tink-android` 1.24.0 resolves from
Maven Central; `PBKDF2WithHmacSHA256` at 600,000 iterations over a `char[]` and a 16-byte salt gives a 32-byte key in about
250 ms on a build machine; that key goes straight into `com.google.crypto.tink.subtle.AesGcmHkdfStreaming(key,
"HmacSha256", 32, 4096, 0)`, a `StreamingAead`, with **no keyset and no registration**; a 1 MB stream round-trips
byte for byte; and a wrong passphrase, a flipped byte, a truncated file and wrong associated data **all fail the same
way** (`IOException: Tag mismatch`). **Not run:** the same on a phone (API 26 is where `PBKDF2WithHmacSHA256` starts to exist;
how long 600,000 iterations take there is device row 2.7-c).

## Decision
**1. The layout.** A 29-byte cleartext header, then the ciphertext of the **same XML document the plain export writes**:

| Bytes | Content |
|---|---|
| 0..7 | magic `SMSORGEN` |
| 8 | format version, `1` |
| 9..12 | PBKDF2 iterations, unsigned big-endian |
| 13..28 | salt, 16 random bytes (`SecureRandom`) |
| 29.. | `AesGcmHkdfStreaming` ciphertext, 4,096-byte segments, **the 29 header bytes as associated data** |

**Lowering the iteration count or swapping the salt makes the file fail**, because both are inputs to the key and the
derived key then differs. The header is **also** associated data, so any change to any header byte fails; today that is
defence in depth, since every byte is either checked by the reader or an input to the key. Mutation testing showed it:
removing the binding at both ends is caught only by the version-one file kept as a test resource, which is what pins it. The reader refuses an iteration count outside 100,000..10,000,000 before it
derives anything, so a crafted file cannot ask a phone for hours of work.

**2. The cipher.** AES-256-GCM with HKDF, in 4 KiB segments, each authenticated, **the last one marked**. A file cut short
at a segment boundary, or with its final segment removed, therefore fails; a construction that did not mark its last segment
would return a short and perfectly authentic plaintext and the user would have a backup missing its tail with no error. This
is tested at exactly 4,096 bytes and at exactly the last segment, not only mid-segment.

**3. The key.** PBKDF2-HMAC-SHA256, 600,000 iterations (stored in the header, so a later version can raise it and still open
this file), a fresh random salt for every export. The passphrase is **NFKC-normalised, then UTF-8**, so the same words typed
on a keyboard that composes differently open the same file.

**4. The passphrase.** At least **12 characters**, entered **twice**, no composition rules (length is what counts, and a
rule that rejects a good passphrase is worse than none). The screen says in so many words that **if it is forgotten the file
cannot be opened by anyone, the app and its authors included**: there is no recovery, no hint and nothing stored.

**5. A wrong passphrase and a damaged file are one error.** The cipher cannot tell them apart, and the app does not pretend to.
The message is "the passphrase is wrong, or the file is damaged", and **nothing is added to the phone** (import's first pass
reads and decrypts the whole file before it writes anything, ADR-0025).

**6. What the app holds in memory.** The passphrase is a `char[]` and the derived key a `ByteArray`; **both are zeroed as soon
as the cipher stream has been built** (as ADR-0014 does for the database passphrase), and `PBEKeySpec.clearPassword()` is
called. This is true of what the app holds. **It is false of what the libraries hold:** `AesGcmHkdfStreaming` keeps its own
copy of the derived key for as long as the cipher object lives (the length of one export or import), and the JVM may have
moved the arrays before they were zeroed. **Two more copies the app cannot zero:** the text field holds what was typed as a `String` until the dialog leaves
the screen, and a passphrase that is not already in NFKC form is normalised into a `String` (an ordinary ASCII passphrase
is not copied). Neither is saved to the instance state or written anywhere. The copy the libraries keep is in process memory only
and is never written anywhere. For import,
the key is derived **once** and reused for both passes, not once per pass.

**7. Detecting an encrypted file.** Import reads the first eight bytes. A file that starts `SMSORGEN` is asked for its
passphrase; anything else goes to the XML reader as before, so a plain file is never offered a passphrase and an encrypted
file is never parsed as XML. An encrypted export is suggested the name `sms-DATE.smsorg`, and **that extension is added to
`.gitignore`**: an encrypted export is still real SMS data and a file nothing else ignores could be committed by accident
(CLAUDE.md). The list of ignored export patterns is per format and grows with each export format (docs/10).

**8. What an encrypted file cannot do.** SMS Backup & Restore cannot read it, and the screen says so beside the choice
(FR-B4), not only here.

## Consequences
- `tink-android` 1.24.0 joins `core:data` (docs/09). Its APK cost is measured and recorded there.
- The domain sees a `BackupCipher` port; `core:data` owns Tink and the KDF. The KDF is slow (a second or more on a phone),
  so export and import already run off the main thread (#67) and say what they are doing.
- Export and import of the plain file are unchanged. A file exported with a passphrase on one phone opens on another with
  the same app and the passphrase; nothing about the phone is in the key.
- **Not built:** changing the passphrase of an existing file, a hint, biometric storage of the passphrase, and encrypted MMS
  (step 2.7d adds MMS to both formats).

## Alternatives considered
- **A Tink keyset wrapped by a derived key.** More machinery for no benefit here: there is nothing to rotate and a keyset
  would only add a second header to authenticate.
- **AES-GCM over the whole file.** Needs the whole file in memory, which streaming (2.7a) exists to avoid, and a 10,000-message
  export is tens of megabytes.
- **Argon2.** Better against GPUs, but not in the platform and a native dependency for one screen; PBKDF2 at 600,000 iterations
  is the figure OWASP gives for it and the iteration count is in the header.
- **Telling "wrong passphrase" from "damaged".** Not possible without a separate verifier, and a stored verifier would be
  an oracle for guessing the passphrase offline.
