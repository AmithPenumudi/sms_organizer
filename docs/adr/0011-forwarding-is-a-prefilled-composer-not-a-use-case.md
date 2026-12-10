# 0011. Forwarding is a pre-filled composer, not a use case
Date: 2026-12-10 · Status: Accepted

## Context
`02-architecture.md` §3.2 listed `ForwardMessage` next to `DeleteMessages` and
`MarkRead` as one domain use case of FR-M18, "taking a list so the UI's
selection mode has one call rather than a loop". Step 1.7b is the step that
builds forwarding, and the specification it has to satisfy is one sentence --
TC-FWD-01, `07-testing.md` §3.16:

> Forward a message: the composer opens with the body, no recipient, and the
> original thread is unchanged.

Read against that sentence, the §3.2 row does not describe a use case this app
can have.

- **A use case would need the one argument nobody has yet.** Sending needs a
  recipient. The whole of forwarding, from the user's side, *is* choosing one:
  at the moment the menu item is tapped there is a body and nothing else, and
  the next thing that happens is a screen where somebody types a number. A
  `ForwardMessage(messages, to)` could only be called from the composer, which
  already has `SendMessage` and would be calling it with the same two arguments.
- **FR-M18 is singular about this and plural about the rest.** Its own words are
  "Select several conversations or messages for delete, mark read or archive;
  mark everything read; **forward a message** to another conversation; copy a
  message's text." The list belongs to delete and mark-read, which is why
  `06-implementation-plan.md` 1.7d -- selection mode -- lists those two and not
  this one.
- **"The original thread is unchanged" is a claim about a write that does not
  happen.** There is no provider call in forwarding to get right. The row
  appears when the user sends from the composer, addressed to whoever they
  chose, and the provider threads it on that address.

So the question this ADR settles is not how to implement a use case. It is
whether forwarding is a write at all.

## Decision
**There is no `ForwardMessage`.** Forwarding is navigation to the existing
compose destination with the message's body as its `body` argument and its
`address` argument left null, and the write is the composer's own `SendMessage`
once the user has chosen a recipient.

- The menu item lives on the bubble's long-press menu, beside 1.7a's Copy and
  Details (`MessageActions` in `feature:conversation`). It closes the menu and
  reports the `Message`; it touches nothing else.
- What the composer is opened with is decided in one named function in the
  composition root, `Compose.forwarding(message)` in `:app`, because what a
  destination's arguments are is the graph's decision (docs/03 §3.4) and because
  two of TC-FWD-01's three claims are those two arguments. It is the layer the
  test calls.
- The body is carried **exactly**: no `Fwd:`, no quote marker, no sender line,
  no timestamp, not even trimmed. A forwarded message is the message, and
  anything this app adds is a word the user did not write and has to delete.
- The address is **null on purpose**. Pre-filling `message.address` would mean
  the obvious gesture -- type nothing, press send -- posts somebody's message
  back to them.
- No module gains a dependency, no interface is added and no fake is written.
  `feature:conversation` already sees `core:model`; `:app` already owns the
  graph.

## Consequences
- **FR-M18 is still met and `02-architecture.md` §3.2 is corrected in the same
  PR**, per CLAUDE.md: the row now names `DeleteMessages` and `MarkRead` and
  says forwarding has no use case, with a pointer here.
- **Forwarding writes nothing, so there is nothing to undo.** It is the one
  action in step 1.7 that needs no snackbar and no deferred window (ADR-0009):
  until the user presses send in the composer, nothing has happened, and once
  they have, the message is an ordinary sent message with the ordinary Retry on
  it.
- **Forwarding to several recipients at once is not possible**, because the
  composer takes one recipient (step 1.4e). FR-M18 does not ask for it. When a
  contact picker arrives it is the composer that gains it, and forwarding
  inherits it with no change here.
- **Forwarding several messages at once is not possible either**, and 1.7d must
  not add it on the way past: a selection of five messages has no single body,
  and what to do with five -- five composers, five sends, or one message with
  five bodies joined -- is a product question nothing has asked.
- **v1 forwards text and only text**, and the menu item is absent where there
  is nothing to carry (`canBeForwarded`). The reasoning is `06`'s §1.7b and the
  short version is that an attachment is not a string: its bytes are part rows
  (docs/04 §2), carrying one means *sending* an MMS, and v1 does not send MMS at
  all (FR-M5). A message with an attachment is not offered the item even when it
  also has a caption, because forwarding the caption would drop the picture with
  nothing saying so.
- **The composer is left on the back stack.** Back out of a forward opened by
  mistake and the thread is still there, which is not true of a composer another
  app opened (`popUpTo<Inbox>`) and is the right answer here for the same
  reason: that is where the user came from.

## Alternatives considered
- **A `ForwardMessage(ids, to)` use case called from the composer.** It is
  `SendMessage` with the body read back out of the provider first, which is a
  read the screen already has the answer to. Rejected: a second way to send a
  message is the thing most worth not having two of.
- **Writing the forwarded row at the moment Forward is tapped, to a thread
  chosen in a picker first.** This is the shape the §3.2 row implied, and it
  inverts the user's order: they would choose a recipient before seeing what
  they were about to send, with no draft to edit and no way back. It also makes
  forwarding a destructive-ish action needing an undo, for no gain.
- **Pre-filling the recipient with the original sender, as a convenience.**
  Rejected by TC-FWD-01 explicitly. A forward whose default recipient is the
  person who sent it is a reply with extra steps, and one mis-tap sends it.
- **Prefixing the body with "Fwd:" or with the sender's name, as some SMS apps
  do.** Rejected. It is words the user did not write, in a message they are
  about to send under their own name, and an SMS is billed per 160 characters --
  a prefix can turn one message into two. Nothing stops the user typing it
  themselves.
- **Forwarding an MMS by copying its part rows.** This is the real feature and
  it is a different job: insert a message row, copy each part's bytes through
  the provider, and send it with `SmsManager.sendMultimediaMessage`, which v1
  does not do (FR-M5). It belongs with sending MMS, not with pre-filling a text
  field, and it is not in phase 1.
