package app.smsorganizer

import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.domain.LabelMaintenance
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.domain.MessageRepository

/**
 * Repositories that replace the real ones for a whole build type.
 *
 * It exists for exactly one caller: the `benchmark` build type, which needs a
 * list long enough to measure and must not read or write anyone's real messages
 * to get it (ADR-0006). [AppContainer] asks for it once and falls back to the
 * provider-backed repositories when there is none, which is every build that
 * ships.
 *
 * This holder is in `src/main` because it names only interfaces. The function
 * that *supplies* one is deliberately not: it is declared once in
 * `src/noBenchmarkData/` for the debug and release builds, where it returns
 * null, and once in `src/benchmark/`, which is the only variant that compiles
 * the code able to fabricate messages.
 *
 * @param labels needed because the receive pipeline takes one; the benchmark
 *   build never receives a message, so this is never called -- it is here so
 *   that the build which fabricates messages does not open the app's real
 *   encrypted database either.
 * @param labelMaintenance likewise: the benchmark build never deletes a message or
 *   reconciles, and throws if asked (ADR-0019).
 * @param blockedSenders likewise: the benchmark build keeps the in-memory set
 *   so that it never opens the app's real database.
 * @param conversationMeta likewise: no pins and no archive, and the benchmark never writes one.
 * @param showsInboxWithoutRole lets the inbox render in a build that does not
 *   hold the SMS role. Needed because [MainActivity] gates the inbox on the
 *   role, and a benchmark build must never ask for it: the role would make a
 *   build full of fabricated messages the phone's real SMS app.
 *
 * `LongParameterList` is suppressed: each parameter is a different store the benchmark build
 * replaces, and a holder around them would only move the list (the same reason `AppContainer`
 * gives for its own wiring).
 */
@Suppress("LongParameterList")
internal class RepositoryOverrides(
    val messages: MessageRepository,
    val contacts: ContactRepository,
    val labels: LabelRepository,
    val labelMaintenance: LabelMaintenance,
    val blockedSenders: BlockedSenderRepository,
    val conversationMeta: ConversationMetaRepository,
    val showsInboxWithoutRole: Boolean,
)
