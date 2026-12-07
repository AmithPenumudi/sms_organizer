package app.smsorganizer.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.smsorganizer.AppContainer
import app.smsorganizer.core.telephony.ComposeRequest
import app.smsorganizer.feature.compose.ComposeRoute
import app.smsorganizer.feature.compose.ComposeViewModel
import app.smsorganizer.feature.conversation.ConversationRoute
import app.smsorganizer.feature.conversation.ConversationViewModel
import app.smsorganizer.feature.inbox.InboxRoute
import app.smsorganizer.feature.inbox.InboxViewModel
import kotlinx.serialization.Serializable

/** The conversation list. Its category tabs (FR-S2) become an argument in 2.1. */
@Serializable
internal data object Inbox

/** One open thread (docs/03 §3.4). A notification tap opens this (ADR-0007). */
@Serializable
internal data class Conversation(
    val threadId: Long,
)

/**
 * A message to somebody who is not already a thread (docs/03 §3.4). Both
 * arguments are nullable: the user starting one from the inbox supplies
 * neither, and a `SENDTO` may carry a recipient, a body, or both (FR-M8).
 */
@Serializable
internal data class Compose(
    val address: String? = null,
    val body: String? = null,
)

/**
 * The single activity's navigation graph (docs/03 §3.4), with the type-safe
 * routes that section specifies.
 *
 * [openConversation] is the thread a notification tap asked for, which is a
 * parameter rather than something read from the intent here so that the one
 * place that knows the intent's shape is [app.smsorganizer.MainActivity].
 *
 * Only the two destinations that exist are here. `Compose`, `Search`,
 * `Settings` and `Blocked` join as their steps build them, so this graph never
 * offers a route to a screen that has not been written.
 */
@Composable
internal fun SmsOrganizerNavHost(
    container: AppContainer,
    openConversation: Long?,
    onConversationOpened: () -> Unit,
    openCompose: ComposeRequest?,
    onComposeOpened: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()

    LaunchedEffect(openCompose) {
        if (openCompose != null) {
            // `popUpTo` for the same reason the conversation does it: back from
            // a composer another app opened goes to the inbox, not to whatever
            // was on screen when the intent arrived.
            navController.navigate(Compose(openCompose.address, openCompose.body)) {
                popUpTo<Inbox>()
                launchSingleTop = true
            }
            onComposeOpened()
        }
    }

    LaunchedEffect(openConversation) {
        if (openConversation != null) {
            // `popUpTo` so the back stack is the same whether the conversation
            // was reached from the inbox or from a notification: back goes to
            // the inbox, never to whatever thread happened to be open before.
            navController.navigate(Conversation(openConversation)) {
                popUpTo<Inbox>()
                launchSingleTop = true
            }
            onConversationOpened()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Inbox,
        modifier = modifier,
    ) {
        inboxDestination(container, navController)
        conversationDestination(container, navController)
        composeDestination(container, navController)
    }
}

/** The conversation list, and the two ways out of it. */
private fun NavGraphBuilder.inboxDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Inbox> {
    val viewModel: InboxViewModel =
        viewModel(
            factory = viewModelFactory { initializer { InboxViewModel(container.observeInbox) } },
        )

    InboxRoute(
        viewModel = viewModel,
        onOpenConversation = { threadId -> navController.navigate(Conversation(threadId)) },
        onComposeNew = { navController.navigate(Compose()) },
    )
}

private fun NavGraphBuilder.conversationDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Conversation> { entry ->
    val threadId = entry.toRoute<Conversation>().threadId

    // No key: each back stack entry is its own ViewModelStoreOwner, so two
    // threads opened one after the other get a ViewModel each rather than
    // sharing one that still holds the first thread.
    val viewModel: ConversationViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        ConversationViewModel(
                            observeConversation = container.observeConversation,
                            sendMessage = container.sendMessage,
                            retrySend = container.retrySend,
                            downloadWaitingMms = container.downloadWaitingMms,
                            simRepository = container.simRepository,
                            threadId = threadId,
                        )
                    }
                },
        )

    ConversationRoute(
        viewModel = viewModel,
        onBack = { navController.popBackStack() },
    )
}

/**
 * A message to somebody new, started from the inbox or arriving as a `SENDTO`
 * from another app (FR-M8).
 */
private fun NavGraphBuilder.composeDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Compose> { entry ->
    val route = entry.toRoute<Compose>()

    val viewModel: ComposeViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        ComposeViewModel(
                            sendMessage = container.sendMessage,
                            simRepository = container.simRepository,
                            address = route.address,
                            body = route.body,
                        )
                    }
                },
        )

    ComposeRoute(
        viewModel = viewModel,
        onBack = { navController.popBackStack() },
        onSent = { threadId ->
            // The composer is not left on the back stack: the message is in the
            // thread now, and backing out of the thread should reach the inbox
            // rather than a composer still holding the recipient it was sent to.
            navController.navigate(Conversation(threadId)) {
                popUpTo<Inbox>()
            }
        },
    )
}
