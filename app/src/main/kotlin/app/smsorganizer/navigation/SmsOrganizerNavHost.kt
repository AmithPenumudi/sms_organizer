package app.smsorganizer.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.smsorganizer.AppContainer
import app.smsorganizer.feature.conversation.ConversationRoute
import app.smsorganizer.feature.conversation.ConversationViewModel
import app.smsorganizer.feature.inbox.InboxRoute
import app.smsorganizer.feature.inbox.InboxViewModel
import kotlinx.serialization.Serializable

/** The conversation list. Its category tabs (FR-S2) become an argument in 2.1. */
@Serializable
internal data object Inbox

/** One open thread (docs/03 §3.4). Notification deep links land here in 1.5. */
@Serializable
internal data class Conversation(
    val threadId: Long,
)

/**
 * The single activity's navigation graph (docs/03 §3.4), with the type-safe
 * routes that section specifies.
 *
 * Only the two destinations that exist are here. `Compose`, `Search`,
 * `Settings` and `Blocked` join as their steps build them, so this graph never
 * offers a route to a screen that has not been written.
 */
@Composable
internal fun SmsOrganizerNavHost(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = Inbox,
        modifier = modifier,
    ) {
        composable<Inbox> {
            val viewModel: InboxViewModel =
                viewModel(
                    factory = viewModelFactory { initializer { InboxViewModel(container.observeInbox) } },
                )

            InboxRoute(
                viewModel = viewModel,
                onOpenConversation = { threadId -> navController.navigate(Conversation(threadId)) },
            )
        }

        composable<Conversation> { entry ->
            val threadId = entry.toRoute<Conversation>().threadId

            // No key: each back stack entry is its own ViewModelStoreOwner, so
            // two threads opened one after the other get a ViewModel each
            // rather than sharing one that still holds the first thread.
            val viewModel: ConversationViewModel =
                viewModel(
                    factory =
                        viewModelFactory {
                            initializer { ConversationViewModel(container.observeConversation, threadId) }
                        },
                )

            ConversationRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
