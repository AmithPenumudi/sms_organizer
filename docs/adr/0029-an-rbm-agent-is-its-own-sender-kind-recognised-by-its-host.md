# 0029. An RBM agent is its own sender kind, recognised by its host and nothing else
Date: 2026-12-15 · Status: Accepted · Superseded in part by 0030 (decision 3, the key, is amended for the encoded form; the Context paragraph on decoding is clarified, not withdrawn)

## Context
On the owner's phone, Google Messages (the default SMS app before this one) mirrored RCS business conversations into the Telephony provider as
MMS rows (`m_type=132`, creator `com.google.android.apps.messaging`) with readable text. Their sender is not a DLT header but a Google RBM agent
URI of the form `<name>_<generated id>_agent@rbm.goog`. `SenderParser` read such an address as UNKNOWN, and the classifier only scores content for
*business* senders, so a bank's debit alert landed in **Personal**, under a name that is a string of underscores. Two earlier theories were wrong and
are dropped: that the local part encodes something (it is plain text), and that the id could be decoded (it is not an encoding).
**Both clauses are about the local part of the agent URI, and both stand: the local part is plain text and the generated id in it is not an encoding of anything.** **They say nothing about a different field,
and the sentence must not be read as closing off decoding:** the thread's **canonical address** is not the local part, it is the **whole URI**, and it holds the **unpadded base32 of that whole plain URI**
(observed 2026-12-15 on the owner's phone: the plain `..._agent@rbm.goog` is in the MMS `addr` table, the base32 of the same URI is what the inbox row rendered, and the conversation screen, which resolves from
the message's own address, showed the readable name). The first reading of this paragraph missed that second field because the `addr` query that was run returned the plain URI and the other form was assumed
not to exist; this paragraph did not say which field it was observed in. **ADR-0030 holds the decision on the encoded form.**

## Decision
*(Decision 3 below is amended by ADR-0030 for the encoded form only: its key is now the decoded plain address's.)*

**1. The kind is new, and it is not a header.** `SenderKind.RBM_AGENT`. Reusing `DLT_HEADER` was rejected: that kind promises an operator prefix,
a brand and a DLT category that downstream code reads (`-P` means promotional). An agent has none, so all three are null and `isBusiness` is
true. The test for it is in `SenderParserRbmTest` and asserts the kind itself.

**2. The test is the domain, not a heuristic.** Exactly one `@`, a non-empty local part, and a host that **equals** `rbm.goog`, whole and
case-insensitively. A suffix or substring match was rejected and is a named mutant: `x@notrbm.goog` and `x@rbm.goog.evil.example` are not agents.
It is tried after every other shape, so nothing that parsed before can change (checked over the committed corpus and a table of earlier shapes).

**3. The key does not move.** `senderKey` is the whole normalised address, as it was when this was UNKNOWN, and the block key is `(OTHER, address)`.
An override or a block stored before this change still applies. Using `BRAND` was rejected: that key means a DLT brand across operator routes.

**4. The name is read from the local part and fails soft.** Drop a trailing `_<id>_agent`, underscores to spaces, capitalise each word; a saved
contact's name wins; a local part with no word yields no name and the address is shown. **What this rests on: one observed id.** The
id token is required to have **at least one digit** and six or more characters, a deliberate narrowing: the shape seen has digits, and a pattern
without that requirement eats `_foodstuffs_agent`. The cost is that an agent whose id has no digit shows as *Example Bank Ltd Agent*.

**5. `CLASSIFIER_VERSION` goes to 2**, so the next scan re-labels the rows already stored as Personal. **The cost, named:** every install re-scans once
(ADR-0018: ordinary work, resumable). User overrides survive (docs/05 §3).

## Consequences
- An agent's debit alert is Transactional, its promotion Promotional, its OTP Transactional with a copy chip; the same words from a phone number stay Personal.
- The earlier owner decision to leave these threads out of counts is void: they are classified like any business sender.
- `ContactNaming` asks the parser for a name only after the contact lookup; the lookup path itself is not changed (an agent id with digits may already be treated as a possible number by `couldBeAPhoneNumber` and go to the contacts provider; this decision neither adds nor removes that).
- **Two agent ids of one brand are two senders** (a bank's transactional agent and its promotional agent are different addresses), so "Move to..." and "Block" act on one route and not on the brand, unlike a DLT header. Not breaking a stored override beats tidiness, so the key stays; this rests on having seen **one** id, and there is no evidence yet that a brand runs two.
- Not established: whether new agent messages arrive while this app holds the role (docs/07 row 2.8b-a).
