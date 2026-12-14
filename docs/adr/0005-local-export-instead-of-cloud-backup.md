# 0005. A local export in v1, instead of waiting for cloud backup
Date: 2026-12-04 · Status: Accepted

## Context
`01-requirements.md` put backup in phase 5 as FR-L4: an encrypted backup to
Google Drive with a user-held key. Two things changed that calculation.

Microsoft is retiring SMS Organizer with no migration tool and no replacement,
which is what users of a messaging app actually fear: not that the app is bad,
but that leaving it costs them their messages. Anyone choosing this app is
choosing it *because* of that, and asking them to wait until phase 5 for a way
out is asking for the same trust Microsoft just spent.

The second is cost. A Drive backup needs an account, OAuth, `INTERNET`, a Play
Data safety declaration and a key-management design. A local export needs a file
picker and a serialiser, and `SmsBackupRestoreWriter` is testable without a
network at all.

## Decision
Ship a **local** export and import in v1 (FR-B1..B4), in the XML format SMS
Backup & Restore uses, through the Storage Access Framework. Cloud backup stays
in phase 5 and stops being the only way out.

The format is not ours. It is what the most-installed Android SMS backup app
writes, so an export can be read by something other than us -- which is the
whole point.

## Consequences
- The app still has **no `INTERNET` permission** (NFR-1). SAF needs none either,
  which is why the file picker rather than a path in app storage.
- A plain XML export is readable by anything that can open the file. FR-B4 says
  the app says so before writing one and offers a passphrase instead; an export
  that quietly produces a readable copy of every OTP the user has ever received
  would be a worse privacy failure than anything else in this app.
- Import writes into the system provider, which only the default SMS app may do,
  so restore is gated on holding the role (FR-M13 read-only mode covers it).
- Archive, pin and mute are not in the format and are not exported
  (`04-data-storage.md` §3). Messages travel; our metadata does not.
- De-duplication is on (`address`, `date`, `body`), because a user who imports
  the same file twice should not get two of everything.

- **A plain export can leave the phone, by the user's choice.** The Storage Access Framework picker offers every
  document provider on the phone, a cloud account included. The app never sends anything (NFR-1 stays literally
  true) and still cannot see or control where a file goes after the picker, so the warning before a plain export
  names that (step 2.7a, FR-B4) instead of the generic "not encrypted".
- **An export is all or nothing** (step 2.7a): a failure at any point, or leaving the screen, deletes the file the
  picker created, so a file that exists is a complete one.
- **XML 1.0 cannot carry every character an SMS can** (controls other than tab, newline and carriage return, lone
  surrogates). They are replaced with U+FFFD and the user is told how many messages were affected, instead of the
  serializer abandoning the file half-written. The replacement is the one lossy step in a round trip.
- **The file's `count` is the number of messages when the export started.** A message that arrives during the export
  is not in it, and one the file cannot represent (an unknown box) is left out and counted in the result.

## Alternatives considered
- **Our own format.** Cleaner to write and worthless to the user: nothing else
  reads it, which defeats the reason for having an export.
- **Waiting for FR-L4.** Leaves the app's only exit door locked until phase 5.
- **Copying the SQLite file.** Not portable, not readable by other apps, and
  tied to the provider's schema on one Android version.
