package app.smsorganizer.feature.conversation.components

import androidx.compose.runtime.Composable
import app.smsorganizer.feature.conversation.ConversationUiState

/** The dialogs a thread can have open: why it is in this category, and why a block was refused (step 2.19). */
@Composable
fun ThreadDialogs(
    state: ConversationUiState,
    onDismissWhy: () -> Unit,
    onDismissBlockRefused: () -> Unit,
) {
    state.explanation?.let { WhyCategoryDialog(it, onDismiss = onDismissWhy) }
    if (state.blockRefused) BlockRefusedDialog(onDismiss = onDismissBlockRefused)
}
