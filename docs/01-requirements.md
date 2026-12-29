# 01. Requirements and scope

Status: draft v1 (2026-12-02). This file is the ground truth for *what* we build. Everything else in `docs/` explains *how*.

## 1. Product goal

A private Android SMS app for Indian users that replaces Microsoft SMS Organizer. It is a complete default SMS app that automatically sorts every message into **Personal**, **Transactional** and **Promotional**, handles OTPs, and keeps all message content on the phone.

## 2. Who uses it and how

| Stage | Users | Distribution | Consequence for design |
|---|---|---|---|
| v1 (now) | Naruto only, own phone | Sideloaded debug/release APK | No Play review, but we still follow Play rules so nothing has to be rebuilt later |
| Later | Public | Google Play, India first | Privacy policy, Data safety form, Permissions Declaration Form, Play review |

Design rule from day one: **build as if it is going to Play.** That means default SMS role, no message content leaving the device, and permissions requested only after the role is granted.

## 3. Non-goals for v1

- RCS chat (third-party apps cannot read or send RCS; only Google Messages can).
  Not just unsupported: **while this app holds the default SMS role, RCS is off**,
  because Google Messages only runs RCS while *it* holds that role. Every chat
  falls back to SMS/MMS — no typing indicators, no read receipts, lower-quality
  media, weaker group chats. For India that cuts both ways: brands sending RCS
  Business Messaging may fall back to SMS with their DLT headers intact, which is
  what §4 classifies. **What has been observed on a real phone is the other
  shape:** Google Messages, while it held the default SMS role, wrote RCS business
  messages into the provider as MMS rows (`m_type=132`, creator
  `com.google.android.apps.messaging`) with readable text and a sender that is a
  Google RBM agent URI (`<name>_<id>_agent@rbm.goog`), not a DLT header; **the thread's canonical address holds the unpadded base32 of that same text** (ADR-0030). Those
  rows are in the provider and so in this app; they are classified as a business
  sender (FR-S3, ADR-0029). Whether new agent messages keep arriving while this app
  holds the role is **not** established and is device row 2.8b-a. The cost is
  person-to-person chat quality. RCS is a GSMA carrier standard
  rather than a Google protocol, but Google runs the Jibe backend most carriers
  use and exposes no API for it, so this is not a gap we can close — only one to
  tell the user about.
- Cloud sync, accounts, or a server that sees messages.
- Offers or coupon lookup (SMS Organizer used Bing Offers; out of scope).
- Languages other than English UI (Hindi and others are phase 5+).
- Wear OS, tablets-specific layouts.

## 4. Functional requirements

IDs are referenced by the implementation plan (`06`) and the test catalog (`07`).

### 4.1 Messaging core (must work perfectly before anything smart)

| ID | Requirement |
|---|---|
| FR-M1 | App can be set as the default SMS app (Android 8.0+ via `Telephony.Sms.getDefaultSmsPackage`, Android 10+ via `RoleManager.ROLE_SMS`). |
| FR-M2 | Receive SMS (single and multipart), write it to the system SMS provider, and notify. |
| FR-M3 | Send SMS (single and multipart), with sent and delivered status. Failed sends are visible and can be retried. |
| FR-M4 | Dual SIM: show which SIM received a message; choose SIM when sending; remember the last SIM per conversation. |
| FR-M5 | Receive and display MMS (text + images). Sending MMS is v1.1. |
| FR-M6 | Conversation list sorted by latest message; conversation screen with bubbles, timestamps, SIM badge, status. A conversation's preview is the provider's snippet, or **the newest message's text when that snippet is blank** (another app may own the threads table and leave it empty); "Attachment" is only for a newest message that really has no text. |
| FR-M7 | Start a new conversation to a number or a contact. |
| FR-M8 | Handle `SENDTO`/`SEND` intents from other apps (`sms:`, `smsto:`, `mms:`, `mmsto:`, shared text). |
| FR-M9 | Quick reply from the incoming-call screen (`RESPOND_VIA_MESSAGE`). |
| FR-M10 | Mark read/unread, delete message, delete conversation (with undo snackbar). **Opening a conversation marks the whole thread read and takes its notification down**; a message arriving into a thread that is already open stays unread (ADR-0032 records that as a deliberate non-goal). While the app is not the default SMS app the provider refuses the write and the count does not change (FR-M13's read-only mode). ADR-0032. |
| FR-M11 | Search across all messages (body and sender). |
| FR-M12 | **When auto-clean will go on to delete the sender's messages, Block says how many and asks first (ADR-0053).** **If a message is scheduled to them, the block is refused before that warning is shown** (ADR-0047): a block that cannot happen does not first ask you to confirm deletions that will not occur. Block a sender **by number or by DLT/alphanumeric header** (`AX-HDFCBK-T`); blocked messages go to a Blocked folder, no notification. Blocking a header blocks the brand, not one operator route: `AX-HDFCBK-T` and `VM-HDFCBK-T` are the same sender to the user. **A block is about that person writing to the user, and does not reach into a group they are also in**: their group messages notify like anyone else's, which is what the Blocked folder has always done with such a thread (step 2.20, ADR-0048). **It silences, it does not keep their messages off the phone**: a blocked sender's picture message is downloaded before it is judged, so blocking does not stop them spending the user's mobile data. **A blocked contact can never have a pending message** (step 2.19, ADR-0047): you cannot block a contact while a message is genuinely scheduled to them (the block is refused, with a dialog), and you cannot schedule or send to an already-blocked contact (refused, and your words are kept). A failed, missed or interrupted scheduled message does **not** prevent a block: a user can always block a spammer. |
| FR-M13 | If the app stops being default, it switches to read-only mode and shows a banner to make it default again. |
| FR-M14 | Contact names and photos shown where the sender is a saved contact. |
| FR-M15 | Archive a conversation. Archived threads leave the inbox and live in an Archived folder; **an incoming message brings an archived thread back; your own activity does not** (the owner, 2026-12-28): a new incoming message returns it to the inbox and notifies normally, and a message you send or schedule in it leaves it archived. **Exception** (the owner, 2026-12-28): an MMS still waiting to be downloaded brings the thread back but does not notify; the notification is posted when the download succeeds, so a download that fails is never announced (step 1.5d-i, ADR-0043). **A message arriving by import counts as incoming:** a received message written by a backup restore brings the thread back, once per thread and silently; a message the user sent does not, and neither does a blocked sender's (step 2.22, ADR-0050). |
| FR-M16 | Pin a conversation. Pinned threads sort above the rest, newest-first among themselves, in every tab. |
| FR-M17 | Add an unsaved number to contacts, or open the existing contact, from a conversation and from the inbox row. |
| FR-M18 | Select several conversations or messages for delete, mark read or archive; mark everything read; forward a message to another conversation; copy a message's text. |
| FR-M19 | Mute a conversation: no notification and no sound, while it stays in the list and keeps its unread count. Distinct from blocking, which hides the messages. |
| FR-M20 | Message details: exact sent and received time, which SIM carried it, delivery status, and the sender address as it arrived. |
| FR-M21 | Schedule a message for a chosen time, **exactly** when the user has allowed exact alarms and **otherwise within a few minutes, which the picker says**. A scheduled message survives a reboot and an app update, can be edited (text, time, SIM) or cancelled before it fires, and the app says plainly when it did not go, in four cases: it **failed to send** (the app could not hand it to the phone), it was **interrupted** (the app stopped mid-send, so it may or may not have gone), it was **missed** (the phone was off or the app asleep and the time was more than **one hour** ago: it is **not** sent on its own, and the user may send it now or discard it), or it **vanished** (the alarm fired and nothing was there). **Deleting a conversation takes its scheduled messages with it** (pending and failed alike; the recipient is the app's own key for "the same person"), and one that falls due while that delete is waiting out its undo window is held and sent only if the user undoes (up to about eleven seconds late). ADR-0046. A message the phone's radio later fails to deliver is an ordinary failed message with Retry. **Guarantee and its limit:** a scheduled message lives in the encrypted database and is lost with it if the Keystore key is lost (docs/04 §4); the app reports the case it can see and cannot recover it. ADR-0024. |

### 4.2 Smart inbox

| ID | Requirement |
|---|---|
| FR-S1 | Every message gets exactly one category: Personal, Transactional or Promotional. |
| FR-S2 | Inbox has three tabs; a conversation appears in the tab of its category (see `05` for how a conversation's category is chosen). Each tab shows its own unread count. The count is of unread **conversations**, not of unread messages; the per-conversation count of unread messages (FR-M19) is a different number, shown on **every** row since step 2.5b (received SMS and MMS, ADR-0023). |
| FR-S3 | Categorisation uses India DLT sender headers first (`-T`, `-S`, `-P`, `-G`), then content rules, then (v1.1, ADR-0042) an on-device ML model. A Google RBM agent address (host exactly `rbm.goog`) is a business sender with no DLT header: it is classified by content, and shown by a name read from its address (ADR-0029). |
| FR-S4 | OTP detection: extract the code; notification has a **Copy OTP** action; OTP chip in the conversation. |
| FR-S5 | "Move to…" on a conversation changes its category and remembers it for that sender (sender override). |
| FR-S6 | First launch scans the whole existing inbox and categorises it, with progress; 10,000 SMS in under 60 s on a mid-range phone. |
| FR-S7 | Promotional notifications are silent by default (own notification channel the user can change). |
| FR-S8 | Optional auto-clean, off by default, as **two independent switches each with its own N**: delete **OTPs** older than N days and **promotions** older than N days. "OTPs" means messages that are **only a one-time code** (no amount, no masked account: a code that arrives with a transaction is the only record of it and is kept), and "promotions" means Promotional-labelled marketing **the user did not file themselves** (a sender moved to Promotions by the user is never auto-cleaned). Only received, **read** messages with a known date from senders that are not saved contacts, **in conversations that are not pinned**, are ever deleted. Turning a switch on, or making N smaller, first shows how many messages would go and changes nothing until confirmed. At most 1,000 per switch per run. **It does not run without the SMS role or without contacts access** (without contacts it could not tell a friend from a stranger), and Settings then does not let a switch be turned on and says why. **While a switch is on, old messages in the Blocked folder are deleted too, by age alone** (read or unread, any kind, saved contacts, pinned, sent and undated included; drafts and unsent messages kept), older than the longer of the ages in use, and only after the user has confirmed a count that included them (ADR-0045). ADR-0021. |
| FR-S9 | A conversation can show *why* it is in its category (e.g. "Sender header ends in -P"): the category the inbox put it in, and the one signal that decided it, read from the conversation's **newest** message, whose label is what the tab follows (`05` §7). **Built in 2.2 (step 2.2d): that conversation-level answer. Not built in 2.2: a per-message "why" (long-press a message and see why that one was called what it was), which this requirement originally asked for -- the owner decides whether it is wanted and in which step.** |
| FR-S10 | While a call is in progress, every screen that can show an OTP shows a warning above it: no genuine bank, delivery service or company asks for an OTP on a call. The warning appears for any call the phone is in, cellular or app-based. |
| FR-S11 | Optional (Settings, off by default): while a call is in progress, OTP codes are masked until tapped -- in the OTP chip, in the message text, and in the inbox, search and Blocked previews -- and the Copy OTP notification action is **not offered**, and one posted before the call copies nothing when tapped. **Built this way and not as first written ("asks for confirmation"): a notification action cannot show a dialog, and a confirmation the caller can talk the user through protects less than an action that is not there (ADR-0020).** A notification's own text is drawn by the system and cannot be masked. **The default was questioned twice on 2026-12-16 -- once from a screenshot of the owner's own Transactions tab, once from an emulator dump -- because a one-time code is legible in a list preview when no call is in progress. That is this requirement working, not failing, and the owner confirmed the default stands: masking is for the one threat ADR-0020 names, a caller on the line, and a preview that hides the code the user opened the app to read would cost every user something to protect against nothing.** |
| FR-S12 | Settings has a switch per notification channel for the four kinds of message that can arrive -- Personal, OTPs, Transactional, Promotional -- off meaning the message is still received, labelled and in its tab, but not announced (step 2.10, ADR-0041). **Each row also shows what Android itself allows**: the app's switch is a second gate and never a louder one, so a channel the user has blocked in Android's own settings reads off, cannot be switched on here, and says who turned it off. **There is deliberately no fifth switch for "Failed to send".** The other four suppress information that arrived anyway and stays in the app; a send failure is the app telling the user that something *they* sent never reached anyone, and switched off, the thread would look sent and they would learn of it only when the other person says they never heard. It is the only signal that something was **lost** rather than merely not announced, and that asymmetry is the reason -- recorded here so nobody adds the fifth switch later thinking it was an oversight. It stays a real Android channel, so a user who truly wants it silent can do that in the system's settings; the app does not offer it as a choice and does not take it away, and the Settings row says so. |

### 4.3 Data ownership (FR-B)

Microsoft is retiring SMS Organizer without a migration tool, which is a fair
warning about what happens to messages that live only inside one app. These
requirements exist so this app never puts a user in that position.

| ID | Requirement |
|---|---|
| FR-B1 | Export every message to a file the user picks, in the XML format SMS Backup & Restore uses, so other apps can read it. **Picture and group messages are included with their attachments** (step 2.7d, ADR-0028); an attachment over 6 MiB is left out and the result says so, and a picture message still waiting at the carrier has nothing on the phone to save and is counted. |
| FR-B2 | Import that same format, writing messages into the system provider. An import never duplicates a message that is already there. **Picture and group messages are imported with their attachments** (step 2.7d); an attachment the backup left out is replaced, in the message, by a line saying so, and the result counts them. |
| FR-B3 | Export and import are local: a file on the device, no account, no network. The app still has no `INTERNET` permission (NFR-1). |
| FR-B4 | A plain export is readable by anything that can open the file, so the app says so before writing one, and offers a passphrase-encrypted export instead. **An encrypted export is this app's own format: only this app can read it, not SMS Backup & Restore.** Only the plain export keeps FR-B1's promise that other apps can read what this one writes. |

### 4.4 Privacy and appearance (FR-P, FR-U)

| ID | Requirement |
|---|---|
| FR-P1 | Optional app lock, off by default, in Settings: biometric or device credential, with a configurable grace period after leaving the app (every time, 30 seconds, **1 minute by default**, 5 or 15 minutes). **The lock requires a device screen lock: it cannot be turned on without one, and if the screen lock is removed afterwards the app stays closed, saying so, until one is set again** (a deliberate lockout: the phone is then open to anyone holding it, which is the state this user asked to leave; turning the lock off in Settings is never blocked). While it is on, screenshots and the recent-apps preview are blocked, and **new messages still arrive and are stored, classified and notified: the lock covers the screens, not the receiving** (NFR-3). A notification's own text is drawn by the system and is not covered (FR-P2). ADR-0027. |
| FR-P2 | Optional hidden conversations (needs FR-P1): a thread can be moved behind the lock. No notification preview, not in search while locked. |
| FR-U1 | Theme: Light, Dark, or follow the system (the default). The choice persists across restarts. |

### 4.5 Later phases (designed for, not built in v1)

| ID | Requirement | Phase |
|---|---|---|
| FR-L1 | Cards: bill due date, bank balance/transaction, flight/train PNR | 4 |
| FR-L2 | Reminders for bills and travel | 4 |
| FR-L3 | Signed downloadable rule pack (new bank formats without app update) | 4 |
| FR-L4 | Encrypted backup to Google Drive with a user-held key (the *local* export of FR-B1 is v1 instead; see ADR-0005) | 5 |
| FR-L5 | Spam detection for 10-digit senders with links | 5 |

## 5. Non-functional requirements

| ID | Area | Requirement |
|---|---|---|
| NFR-1 | Privacy | No message body, sender or extracted field leaves the device. No analytics SDK, no ads SDK. The app has no `INTERNET` permission in v1. **The app never sends data off the phone; a file the user exports is theirs.** Where an exported file goes after the system picker, a cloud-backed location such as Drive or OneDrive included, is the user's choice and outside the app's reach, which is why a plain export says so before it is written (FR-B4). |
| NFR-2 | Security | App-owned data (categories, overrides, OTPs, later cards) is stored encrypted (SQLCipher, key wrapped by Android Keystore). `allowBackup=false`. The app also keeps no more than its job needs: content the user decided against, or that the provider already holds, leaves no text behind (ADR-0024). |
| NFR-3 | Reliability | Zero lost or duplicated messages. Receiving works when the app process is dead, the phone is in Doze, or the app was just updated. |
| NFR-4 | Performance | Cold start to inbox < 1 s for 10,000 messages (after first scan). Conversation opens < 300 ms. Classifying one message < 5 ms (rules) / < 50 ms (ML, v1.1). |
| NFR-5 | Battery | No polling. Work only on broadcasts, user action, or WorkManager jobs. |
| NFR-6 | Compatibility | minSdk 26 (Android 8.0), targetSdk = latest required by Play (36 at time of writing); compileSdk may run ahead of targetSdk (37.2 as of phase 0.1) because AndroidX requires it — see `09-tech-stack.md` §2. Tested on Pixel emulator + one Xiaomi/Redmi or Oppo/Realme device (aggressive battery managers). |
| NFR-7 | Accessibility | TalkBack labels on all actions, 48 dp touch targets, dynamic font size, contrast ≥ 4.5:1. |
| NFR-8 | Maintainability | Classifier and parsers are pure Kotlin with ≥ 90 % line coverage. Every bug fix adds a regression test. |
| NFR-9 | Data ownership | Messages stay in the Android SMS provider, so uninstalling or switching apps never loses messages. |

## 6. Acceptance for v1 ("done")

1. Used as the only SMS app on Naruto's phone for 14 days with no lost, duplicated or mis-threaded message.
2. On a labelled test set of ≥ 1,000 real Indian SMS, ≥ 80 % land in the correct tab, on rules alone. (≥ 95 % with the ML model is the v1.1 bar, ADR-0042.)
3. OTP copy works from the notification for the top 20 senders Naruto actually receives.
4. Every test case in `07-testing.md` marked *v1* (`✓`) passes in CI on the release commit, and every case marked *v1 device* (`✓ device`) is recorded as passed in `07-testing.md` §7, with the date and the build. A marked case with no test, or no such record, is not met: the criterion stays unmet until it has one or the owner removes the mark.

**The ML model is not part of v1, but the labelled corpus still is** (ADR-0042): criterion 2 and `TC-CL-16` cannot be measured without it.
