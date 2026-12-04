# 0001. Native Kotlin app that is the default SMS app
Date: 2026-12-02 · Status: Accepted

## Context
Android only lets the default SMS app write to the SMS store and receive `SMS_DELIVER`. Google Play only allows full SMS read access to the default SMS handler. The app is sideloaded for now but may go to Play later.

## Decision
Build a complete default SMS app (send, receive, MMS, notifications, quick reply) natively in Kotlin with Jetpack Compose, minSdk 26.

## Consequences
- Much more work than a "sorter" next to Google Messages (MMS, dual SIM, OEM quirks).
- No rebuild needed to go to Play.
- No RCS: only Google Messages can use RCS, and taking the default SMS role
  turns the user's RCS off rather than merely leaving it unsupported (`01-requirements.md` §3).

## Alternatives considered
- Read-only companion app next to Google Messages: blocked by Play policy except narrow exceptions; cannot notify or act before the user sees the message.
- Flutter / React Native: every telephony API needs a native bridge; no iOS benefit because iOS has no default SMS app role.
