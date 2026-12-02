# 04. How messages are stored

Status: draft v1 (2026-12-02).

## 1. Two stores, one rule

| Store | Owner | Holds | Encrypted? |
|---|---|---|---|
| **Telephony provider** (`content://sms`, `content://mms`, `content://mms-sms`) | Android | The messages themselves: sender, body, time, thread, read/seen, type (inbox/sent/outbox/failed), SIM (`sub_id`), MMS parts | By Android's full-disk/file-based encryption only |
| **App database** `smsorganizer.db` (Room + SQLCipher) | Our app | Everything *about* messages: category, reason, OTP, classifier version, sender overrides, blocked senders, conversation pins; later cards & reminders | Yes, AES-256 (SQLCipher) |
| **DataStore** `settings.pb` | Our app | User settings (auto-clean days, theme, notification options) | No (holds no message data) |

**The rule:** message content is never copied into the app database. The provider is the source of truth for messages; the app DB is a side table keyed by the provider's ids. Why:

- Switching to another SMS app, or uninstalling ours, never loses a message (NFR-9).
- No duplicate copies of OTPs and balances lying around.
- The provider is what other apps (backup tools, Google's own backup) already understand.

Exception planned for phase 4: extracted fields such as `amount`, `dueDate`, `pnr` are stored in the app DB (encrypted) because they are derived data the provider cannot hold.

## 2. What the Telephony provider gives us

Columns we use from `Telephony.Sms` (exact names, accessed only in `TelephonySmsDataSource`):

| Column | Use |
|---|---|
| `_id` | `smsId`, our key |
| `thread_id` | Conversation id (Android groups by address) |
| `address` | Sender / recipient (e.g. `AX-HDFCBK-T`, `+919876543210`) |
| `body` | Text |
| `date` | Received/sent time (ms) |
| `date_sent` | Time the sender's phone/SMSC sent it (used for de-duplication) |
| `type` | 1 inbox, 2 sent, 4 outbox, 5 failed, 6 queued |
| `read`, `seen` | Unread badges; `seen` stops the system re-notifying |
| `status` | Delivery report status |
| `error_code` | Send failure reason |
| `sub_id` | SIM subscription id (dual SIM) |

MMS: `content://mms` (`_id`, `thread_id`, `date` in **seconds**, `msg_box`, `read`, `sub_id`), parts in `content://mms/part` (`mid`, `ct`, `text`, `_data`), addresses in `content://mms/{id}/addr` (`type` 137 = from, 151 = to).

Conversations: `content://mms-sms/conversations?simple=true` gives `_id` (thread id), `date`, `message_count`, `recipient_ids`, `snippet`, `read`. Recipient ids resolve through `content://mms-sms/canonical-addresses`.

Known OEM differences to handle (from Fossify/QKSMS issue history; verify on device):
- Some Xiaomi/MIUI builds add extra columns or reject unknown ones on insert: insert only the documented columns.
- `sub_id` may be `-1` on single-SIM phones.
- MMS `date` is seconds, SMS `date` is milliseconds: normalise in the data source.

## 3. App database schema (v1)

```mermaid
erDiagram
  MESSAGE_LABEL {
    TEXT kind PK "SMS or MMS"
    INTEGER provider_id PK "Telephony _id"
    INTEGER thread_id "for fast per-thread queries"
    TEXT sender_key "normalised sender, e.g. HDFCBK or 9876543210"
    TEXT category "PERSONAL | TRANSACTIONAL | PROMOTIONAL"
    TEXT reason "USER_OVERRIDE | CONTACT | DLT_SUFFIX | CONTENT | ML | PHONE_NUMBER | DEFAULT"
    REAL confidence "0..1"
    TEXT otp "nullable"
    INTEGER classifier_version
    INTEGER classified_at "epoch ms"
  }
  SENDER_PROFILE {
    TEXT sender_key PK
    TEXT override_category "nullable"
    INTEGER blocked "0/1"
    INTEGER muted "0/1"
    INTEGER updated_at
  }
  CONVERSATION_META {
    INTEGER thread_id PK
    TEXT category "cached category of the conversation"
    INTEGER pinned
    INTEGER archived
    INTEGER last_sub_id "SIM used last time"
  }
  SCAN_STATE {
    INTEGER id PK "always 1"
    INTEGER last_sms_id
    INTEGER last_mms_id
    INTEGER classifier_version
    INTEGER completed_at
  }
  SENDER_PROFILE ||--o{ MESSAGE_LABEL : "sender_key"
  CONVERSATION_META ||--o{ MESSAGE_LABEL : "thread_id"
```

Indexes: `message_label(thread_id)`, `message_label(category, thread_id)`, `message_label(sender_key)`.

Phase 4 adds: `card(id, kind, provider_id, type BILL|TXN|TRAVEL, fields JSON, due_at)`, `reminder(id, card_id, fire_at, state)`.

### Keeping the two stores in sync

| Event | What happens in the app DB |
|---|---|
| New incoming/outgoing message | Label inserted by `ProcessIncomingSms` / `SendMessage` |
| Message deleted in our app | Label deleted in the same use case |
| Message deleted/changed by another app or by Android | Nightly `ReconcileWorker` (and on app start, cheap check of max `_id` and count) removes labels whose `provider_id` no longer exists and labels anything new |
| Classifier rules change | `CLASSIFIER_VERSION` bumped → `ScanInbox` re-labels rows with older version, except `reason=USER_OVERRIDE` |
| Restore from a backup made by another app | Provider ids change → reconcile treats them as new → full re-label (fast, rules only) |

Provider ids can be reused after deletion on some devices, so labels also store `thread_id` and a hash of (`address`, `date`) is checked before trusting an old label. (Implementation detail: `label_fingerprint` column, added if testing shows reuse.)

## 4. Encryption and keys

```mermaid
flowchart LR
  A[First launch] --> B[Generate 32 random bytes<br/>SecureRandom]
  B --> C[Encrypt with AES-256-GCM key<br/>in Android Keystore<br/>alias smsorganizer_db_kek]
  C --> D[Store IV + ciphertext in<br/>filesDir/db.key]
  E[Every open] --> F[Read db.key] --> G[Decrypt with Keystore key] --> H[SupportOpenHelperFactory passphrase] --> I[Room AppDatabase]
```

- Keystore key: `PURPOSE_ENCRYPT|DECRYPT`, GCM, no user authentication required (receivers must work while the phone is locked), StrongBox if available.
- The passphrase byte array is zeroed after the DB opens.
- `android:allowBackup="false"` and `dataExtractionRules` exclude everything, because a restored DB without its Keystore key is unreadable anyway.
- If the Keystore key is lost (factory reset, some OEM bugs), the DB is deleted and rebuilt from the provider by `ScanInbox`. Only sender overrides and pins are lost; we accept that for v1 and add an encrypted export in phase 5.

Library: `net.zetetic:sqlcipher-android` (the current, maintained artifact; the old `android-database-sqlcipher` is deprecated) with `androidx.sqlite`. SQLCipher 4.18 (Aug 2026) added Room 3 support, so we can move to Room 3 without changing the encryption layer.

## 5. Migrations

- `exportSchema = true`; schema JSON committed under `core/database/schemas/`.
- Every schema change ships with a Room `Migration` (or `AutoMigration`) and a `MigrationTest` (see `07-testing.md`, TC-DB-*).
- Never `fallbackToDestructiveMigration()` in release. Because the DB is derived data, a destructive fallback would only lose overrides, but we still treat it as a bug.

## 6. Size and performance budget

| Item | Estimate for 50,000 messages |
|---|---|
| `message_label` rows | ~50,000 × ~120 bytes ≈ 6 MB |
| First scan (rules only) | ~10 s (provider read dominates) |
| Inbox query (combine provider + labels) | < 200 ms with indexes and the conversations table |

## 7. Search

v1 searches the provider directly (`body LIKE ? OR address LIKE ?`, limited to 200 results, run on IO). This is fast enough up to ~50k messages. If it is not, phase 5 adds an FTS4 table in the encrypted DB holding *tokens only for search*, which is the single place we would duplicate content; that needs its own decision record.
