# 0030. An RBM agent's encoded address is the same sender, and the key of the encoded form moves
Date: 2026-12-15 · Status: Accepted · Amends 0029 decision 3 for the encoded form only

## Context
ADR-0029 recognised the plain agent address (`<name>_<id>_agent@rbm.goog`) and kept its key unchanged. A phone then showed that **there are two forms of
the same address**: the message's own `addr` row holds the plain one, and the **thread's canonical address** holds the **unpadded, lower-case base32 of that
same text**. The inbox row's name comes from the canonical address, so it printed the encoded string (`mv4gc3lq...`), because the parser saw no `@` and
returned UNKNOWN. (An earlier note here said there was no base32 at all: the query that was run happened to read the plain form.)

**The user could see the inconsistency themselves, with no code reading:** on one thread, **the conversation screen's title was a correct, readable name** (it resolves from the message's plain
address) **while the inbox row of the same thread showed the encoded string** (it resolves from the canonical address): one screen, two names, same thread, same moment.

**A functional defect, not tidiness, found by a device observation and reachable from the UI.** Two code paths derive a sender key from two different
sources. `Conversation.soleSender` and `blockedBy` (the inbox's Move to..., Block and the Blocked folder) use the **thread's canonical address**; `MessageLabeller`
and `ClassifyAndNotify` use the **message's own address**. For an agent those were different strings, so a **Block made from the inbox row stored a key no
message carries**: incoming agent messages were still labelled and notified, and nothing told the user the block did nothing. The same holds for Move to...:
the override was stored against a key the label path never looks up. Nobody would have seen it fail.

## Decision
**1. The encoded form is the same sender, and its key is the key of the decoded plain address** (the plain text, upper-cased, exactly as in 0029). So
`senderKey` and `blockKey` of an agent are equal whichever form arrived, and a block or move made from the inbox row is the key the label and notification
paths look up. This **moves** the key of the encoded form (it used to be the upper-cased encoded string, as UNKNOWN): that is why this is an ADR and not a fix.

**2. Recognition adds no rule of its own.** The address is tried last, as before; if nothing else took it, it is decoded as RFC 4648 base32 (case-insensitive,
no padding) and the **decoded text goes through the same whole-host test** (one `@`, a non-empty local part, a host that equals `rbm.goog`). The decode is
**total and canonical or nothing**: the bytes are re-encoded and must give back the input, which rejects a bad length, a stray trailing bit, a character outside the
alphabet and padding in one rule; the bytes must be strict UTF-8. Every failure returns "not an agent" and the raw address is shown, as before. There is **no length
rule, no digit rule and no character-class guess** for recognition. `ParsedSender.raw` stays what arrived; the display name is the 0029 rule on the decoded local part.

## Consequences
- **The cost, named: orphaned rows.** **Checked against the only phone we have and found to be zero there:** no block exists on the owner's phone (**observed**: the Blocked screen reads "Nothing is blocked"); no Move to... was made on these threads (**reported by the owner**: an override is not shown anywhere a screenshot could prove empty). The cost is real for anyone who did, nil in this instance, and the instance is one phone. A category override or a block the user already made **from the inbox** on a thread whose address is in the encoded form is keyed
  on the old encoded string and no longer matches. It never affected labelling or notifications, so what is lost is the user's own inbox move or block. **No migration is
  written**; the owner was asked whether any exist. Plain-form rows are untouched.
- **Shadowing, by argument rather than by a test that could fail:** the decode is last, so it cannot take what an earlier shape took. The shortest agent address
  (`a@rbm.goog`) encodes to 16 characters, which no bare brand (at most 9) or short code reaches; a phone number or a header contains a character the alphabet lacks
  (`+`, space, `-`, or a digit 0, 1, 8, 9) in practice, and a string of base32 digits alone cannot decode to text containing `rbm.goog`. A mutant that moves the decode first
  is therefore equivalent and is recorded as such, not as a survivor.
- Evidence rests on **one observed encoded agent** (and two truncated rows): the decoding rule rests on RFC 4648, the recognition on the host test.
