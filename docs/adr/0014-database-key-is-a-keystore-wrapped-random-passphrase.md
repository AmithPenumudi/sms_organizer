# 0014. The database passphrase is 32 random bytes, wrapped by a Keystore key, and a lost key discards the database
Date: 2026-12-12 · Status: Accepted

## Context
`04-data-storage.md` §4 drew the key flow in phase 0: a random passphrase,
encrypted with an AES-GCM key in the Android Keystore, stored in `filesDir`.
Step 2.1 is the step that builds it, and building it turned up five things the
diagram does not say. All of them are about encryption and keys; where the
labels live and what they contain is `04` §3 and is not decided here.

1. **SQLCipher keeps the passphrase.** `sqlcipher-android` copies the array it is
   given into its connection configuration, and every pooled connection re-keys
   from it when it opens -- a write-ahead log opens readers lazily, after the
   first open. §4 says "the passphrase byte array is zeroed after the DB opens";
   zeroing the array SQLCipher holds would make the *next* connection fail to
   open the file.
2. **The library never loads its native code.** The AAR ships `libsqlcipher.so`
   and nothing calls `System.loadLibrary`; the first query otherwise dies with
   `UnsatisfiedLinkError: ... nativeOpen`. Robolectric cannot load it either
   (docs/07 §3.10 has the failure).
3. **The Keystore can say "no" in more than one way.** A fresh install has no
   key; a factory reset or an OEM bug can lose it; a file can be truncated.
   They are one outcome for the database -- nothing can open it -- but they are
   not one outcome for the *file*, which is the same words as "a transient read
   error", and treating those two alike deletes a database for nothing.
4. **Order matters when the key is lost.** Writing the new key first and
   deleting the old database second leaves, if the process dies between them, a
   valid key beside a database it cannot open -- permanently.
5. **Opening is not free and not safe.** It is a Keystore call, a file read and a
   library load, and the first one happens on the receive path.

## Decision
- **The passphrase is 32 bytes from `SecureRandom`**, sealed with **AES-256-GCM**
  under a Keystore key (`smsorganizer_db_kek`: no user authentication, because
  receivers run while the phone is locked; StrongBox where the phone has one).
  The file is `filesDir/db.key`: `[format byte 1][12-byte IV][ciphertext + tag]`.
  The IV is the provider's -- a Keystore key insists on choosing it.
- **Unwrapping and wrapping are the same code with a different key source.**
  `AesGcmWrappingKey` takes a `() -> SecretKey`; the app passes the Keystore's and
  a JVM test passes an ordinary one. The layout, the IV and what counts as
  unreadable are therefore tested on a JVM. Only the Keystore itself is not
  (docs/07 §7.2, row 2.1-a).
- **"No usable key" is: no file, a file that is not a wrapped key (wrong format
  byte, too short, tag mismatch -- which includes a Keystore key that has been
  replaced), or a wrapped value that is not 32 bytes.** A file that *exists and
  cannot be read* is an I/O error and is thrown, not treated as lost.
- **No usable key means the existing database is deleted first, then a new key
  is written, then the database is created** (`openDatabase`). The caller is told
  (`OpenedDatabase.wasRecreated`) so that a rescan can follow -- the provider
  still has every message, and the labels are derived data (ADR-0002). Step 2.2's
  `ScanInbox` is the reader of that flag; nothing reads it in 2.1.
- **SQLCipher is given a *copy* of the passphrase and holds it for the life of
  the process; the app's own array is zeroed** as soon as the builder has run.
  §4's sentence is therefore true of what the app holds and false of what the
  library holds, and says so. The copy is in process memory only and is never
  written anywhere.
- **`System.loadLibrary("sqlcipher")` is called by the app**, once, before the
  first open.
- **The database is opened on first use, off the main thread, and a failure to
  open is a failure of the one call that wanted a label.** `RoomLabelRepository`
  takes a function that yields the database; `AppContainer` passes a `lazy`,
  which does not remember a failure, so the next message tries again. The
  receive path already treats a label that cannot be written as costing the
  label and not the notification.
- **No new manifest permission** (NFR-1): the Keystore and `filesDir` need none,
  and `allowBackup="false"` with empty extraction rules already stops a backup
  carrying a database that its key cannot follow.

## Consequences
- A lost Keystore key costs the labels and the user's sender overrides, and
  nothing else: this is §4's own accepted loss, now with a signal.
- If the key is fine and the *database* is not (a file replaced by something
  else), Room throws on first use and that is not recovered here. The failure is
  contained at the receive path; a rescue for it is not designed.
- The native library adds an ABI split's worth of `.so` files to the APK
  (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`).
- **What a JVM cannot show**, and what therefore needs a phone: that the real
  Keystore accepts this key specification (and StrongBox falls back), that the
  file really is unreadable with plain `sqlite3`, and that a database written
  by one process opens in the next. docs/07 §7.2 rows 2.1-a..2.1-c.
- Room 3 is a later move; SQLCipher 4.18+ supports it and the layer here does
  not change.

## Alternatives considered
- **Use the Keystore key as the passphrase.** It is not exportable, and SQLCipher
  needs the bytes.
- **Derive the passphrase from the Keystore key** (e.g. sign a constant). Works,
  but then losing the key loses the passphrase *and* the ability to say why,
  and a signature scheme is more to get wrong than a random value sealed once.
- **A user-supplied passphrase.** Receivers must work with the phone locked and
  the app closed; there is nobody to ask.
- **`EncryptedFile` / encrypting the labels field by field.** Leaves the schema,
  the indexes and the row count readable, and every query a decryption.
- **No encryption: the table holds classification, not messages.** The labels
  include the one-time passcode the notification action copies (`otp`) and the
  user's sender overrides, which NFR-2 requires to be stored encrypted.
- **Zeroing SQLCipher's copy after the first open.** Breaks every later pooled
  connection (Context, item 1).
