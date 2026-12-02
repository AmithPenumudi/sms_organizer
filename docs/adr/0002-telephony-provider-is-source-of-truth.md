# 0002. Messages stay in the Android SMS provider
Date: 2026-12-02 · Status: Accepted

## Context
We need to store categories, OTPs and overrides. We could copy messages into our own database or keep them in the system provider.

## Decision
The Telephony provider is the only place message content lives. The app's encrypted Room/SQLCipher DB stores metadata keyed by provider `_id` (category, reason, OTP, overrides, later cards).

## Consequences
- Switching or uninstalling the app never loses messages; other backup tools keep working.
- We must reconcile when other apps or Android change the provider (ReconcileWorker).
- Search runs on the provider (LIKE), fine up to ~50k messages.

## Alternatives considered
- Full copy in our DB: duplicate sensitive data, sync bugs, larger attack surface.
