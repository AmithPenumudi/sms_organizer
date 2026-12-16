# 0031. The RCS bot message part is metadata, not an attachment
Date: 2026-12-15 · Status: Accepted

## Context
The conversation screen drew the literal word "Attachment" on its own line **above the picture** of a business (RBM) message. Cause, found by reading the code and then by one
read-only query on the owner's phone: `TelephonyMmsDataSource` keeps every part that is not `text/plain` and not the SMIL layout as an attachment, and the bubble draws a visible
"Attachment" for each one that is not an image. A mirrored RCS business message carries one more part, `application/vnd.gsma.botmessage.v1.0+json` (`name=attachment`, `cl` NULL):
**the GSMA bot message payload, the JSON that describes the brand's rich card.** The card's picture is a separate part and renders normally, which is why the word sat above a
perfectly good image. (The query returned 25 rows, every one that type.)

## Decision
**1. That part is metadata and is not an attachment.** The user has nothing to open, save or forward in it. It is excluded from `Message.attachments` **in the data layer**, beside
`isText` and `isLayout`, which is where the same kind of decision already lives; the bubble is unchanged, and the visible "Attachment" for a real non-image attachment stays as it was.

**2. The family is matched, not the version.** The type is versioned (`v1.0` is the one seen), so the match is the prefix `application/vnd.gsma.botmessage.`, case-insensitively as a media
type is. The prefix ends at the dot: another GSMA type (a file transfer, `application/vnd.gsma.rcs.ft-http+xml`) is a different thing and stays an attachment.

**3. Never an empty bubble.** When excluding it would leave a message with **no text and nothing else to show**, it is kept and the bubble names it as before. A blank text part
does not count as something to show. This rule is the cost of decision 1: it means a card with no picture and no text still says "Attachment", which is untidy and not empty.

**4. The export is unchanged, by construction and by a test.** The backup reads the provider's parts itself (`MmsBackupDataSource`), not `Message.attachments`, so an export still
carries the part: a backup stays faithful and the exclusion is only about what a screen draws.

## Consequences
- **Known, unused source:** that JSON almost certainly holds the card's title and description, which would be better preview text than "Attachment" for a card with no text. **Not read
  here and not built**; recorded so the next person knows it is there and is not a guess about its shape (it has not been opened).
- TalkBack: `attachmentLabel` is separate from the visible text and counts the attachments that remain, so a picture is still announced as a photo. The announcement of the bot part itself
  goes away with the part, which is the point.
- Rests on **one observed type** (`v1.0`); a different bot payload type from another sender would still show the word until it is added to the family.
