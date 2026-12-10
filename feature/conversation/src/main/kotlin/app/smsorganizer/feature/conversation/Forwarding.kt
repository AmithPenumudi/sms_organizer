package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.Message

/**
 * Whether this is a message the app can forward (FR-M18, TC-FWD-01).
 *
 * **v1 forwards text and only text**, and this one line is where that is
 * decided. Forwarding here is the composer opened with a body in it and no
 * recipient (docs/06 §1.7b): the user chooses who to send it to and an ordinary
 * SMS goes out. An attachment is not a string and cannot travel that way -- its
 * bytes live in the part table (docs/04 §2), so carrying one means copying part
 * rows and *sending* an MMS, which v1 does not do at all (FR-M5: MMS is
 * received, not sent). The test is therefore "is this message's whole content
 * its words":
 *
 * - An SMS passes, unless its body is empty -- which no row the provider holds
 *   should be, and which would open a composer with nothing in it.
 * - A text-only MMS passes. Such rows exist -- a subject, or a body longer than
 *   one SMS -- and forwarding one as text loses nothing.
 * - A message with an attachment does **not**, even when it also has a caption.
 *   Offering it would send the caption and drop the photo with no way for the
 *   user to know the picture had not gone. One menu item fewer on a photo
 *   message is the better of the two.
 * - A message still at the carrier does not either, and needs no clause of its
 *   own: a waiting MMS has an empty body by construction
 *   ([Message.waiting]'s own contract), so the first test already answers it.
 *   A second check for it would be a guard nothing can reach -- which is a
 *   mutation survivor waiting to happen, so it is not written.
 *
 * Forwarding an MMS as an MMS is its own job, and it is not in phase 1.
 */
internal fun Message.canBeForwarded(): Boolean = body.isNotBlank() && attachments.isEmpty()
