package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Wires [InboxViewModel] to [InboxScreen] (docs/03 §2).
 *
 * @param onOpenConversation navigation, which is the composition root's job.
 * @param onComposeNew the same, for a message to somebody who is not already a
 *   thread (step 1.4e).
 * @param onSearch the same again, for the search screen (step 1.6a).
 * @param onOpenBlocked the same again, for the Blocked folder (step 1.6d).
 * @param onOpenArchived the same again, for the Archived folder (step 2.5a).
 * @param onOpenScheduled the same again, for the Scheduled screen (step 2.6b).
 * @param onOpenSettings the same again, for the Settings screen -- step 1.8
 *   built it and this step adds the way in (docs/06 §1.8).
 *
 * Deleting is **not** one of these. It does not navigate anywhere and it has to
 * outlive the composition -- the undo window is a timer the ViewModel holds
 * (step 1.6c) -- so it goes straight back to it. The same is true of the
 * selection itself (step 1.7d): a `remember` would lose it on a rotation, and
 * the bulk actions are about rows rather than about where the user goes next.
 * There is no single-thread delete among them, because since 1.7d there is no
 * single-thread delete at all: a row is deleted by being selected.
 */
@Composable
fun InboxRoute(
    viewModel: InboxViewModel,
    onOpenConversation: (Long) -> Unit,
    onComposeNew: () -> Unit,
    onSearch: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenScheduled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    InboxScreen(
        state = state,
        onEvent = { event ->
            when (event) {
                is InboxEvent.OpenConversation -> onOpenConversation(event.threadId)
                InboxEvent.ComposeNew -> onComposeNew()
                InboxEvent.Search -> onSearch()
                InboxEvent.OpenBlocked -> onOpenBlocked()
                InboxEvent.OpenSettings -> onOpenSettings()
                InboxEvent.OpenArchived -> onOpenArchived()
                InboxEvent.OpenScheduled -> onOpenScheduled()
                else -> viewModel.handle(event)
            }
        },
        modifier = modifier,
    )
}

/** The events that change what the inbox holds, as opposed to the ones that leave it. */
private fun InboxViewModel.handle(event: InboxEvent) {
    when (event) {
        InboxEvent.UndoDelete -> onUndoDelete()
        is InboxEvent.ToggleSelection -> onToggleSelection(event.threadId)
        InboxEvent.ClearSelection -> onClearSelection()
        InboxEvent.DeleteSelected -> onDeleteSelected()
        InboxEvent.MarkSelectedRead -> onMarkSelectedRead()
        InboxEvent.MarkSelectedUnread -> onMarkSelectedUnread()
        InboxEvent.MarkEverythingRead -> onMarkEverythingRead()
        is InboxEvent.SelectTab -> onSelectTab(event.category)
        is InboxEvent.MoveSelected -> onMoveSelected(event.to)
        InboxEvent.UndoMove -> onUndoMove()
        else -> handleOrganise(event)
    }
}

/** Pin and archive (step 2.5a), apart from the rest to keep [handle] within detekt's complexity. */
private fun InboxViewModel.handleOrganise(event: InboxEvent) {
    when (event) {
        InboxEvent.PinSelected -> onPinSelected()
        InboxEvent.MuteSelected -> onMuteSelected()
        InboxEvent.ArchiveSelected -> onArchiveSelected()
        is InboxEvent.ArchiveRow -> onArchiveRow(event.threadId)
        InboxEvent.UndoArchive -> onUndoArchive()
        else -> Unit
    }
}
