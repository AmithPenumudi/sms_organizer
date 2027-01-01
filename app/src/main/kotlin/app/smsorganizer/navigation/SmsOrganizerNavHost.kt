package app.smsorganizer.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.telephony.ComposeRequest
import app.smsorganizer.feature.compose.ComposeRoute
import app.smsorganizer.feature.compose.ComposeViewModel
import app.smsorganizer.feature.conversation.ConversationRoute
import app.smsorganizer.feature.conversation.ConversationViewModel
import app.smsorganizer.feature.inbox.ArchivedRoute
import app.smsorganizer.feature.inbox.ArchivedViewModel
import app.smsorganizer.feature.inbox.InboxRoute
import app.smsorganizer.feature.inbox.InboxViewModel
import app.smsorganizer.feature.inbox.ScheduledRoute
import app.smsorganizer.feature.inbox.ScheduledViewModel
import app.smsorganizer.feature.search.SearchRoute
import app.smsorganizer.feature.search.SearchViewModel
import app.smsorganizer.feature.settings.BackupRoute
import app.smsorganizer.feature.settings.BackupViewModel
import app.smsorganizer.feature.settings.BlockedRoute
import app.smsorganizer.feature.settings.BlockedViewModel
import app.smsorganizer.feature.settings.SettingsRoute
import app.smsorganizer.feature.settings.SettingsViewModel
import app.smsorganizer.openSystemNotificationSettings
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** The conversation list. Its category tabs (FR-S2) become an argument in 2.1. */
@Serializable
internal data object Inbox

/**
 * One open thread (docs/03 §3.4). A notification tap opens this (ADR-0007).
 *
 * The two `openAt` arguments say which message to open the thread at, which
 * only a search result supplies (TC-SRCH-01). Two arguments and not a
 * [MessageRef], because a route's arguments are its own fields: nesting one
 * would need a `NavType` written by hand for a pair this reassembles in a line.
 * Both null is the ordinary case -- every other way into a thread opens it at
 * its newest message.
 *
 * The kind travels as its name rather than as [MessageKind] itself, which a
 * route can carry. An enum argument has to be kept from R8 by an
 * `@androidx.annotation.Keep` on the enum, or the minified build obfuscates the
 * name its serializer writes and navigation breaks in release and only in
 * release -- and that annotation would put an Android UI library's obfuscation
 * rules on a data class in `:core:model`, which depends on nothing (docs/03
 * §1).
 */
@Serializable
internal data class Conversation(
    val threadId: Long,
    val openAtMessageId: Long? = null,
    val openAtMessageKind: String? = null,
) {
    /**
     * The message to open at, or null for the newest -- which is also what a
     * name no [MessageKind] answers to comes to. Null unless *both* arguments
     * arrived: half of a reference does not name a message, since both tables
     * number their rows from 1 (docs/04 §3).
     */
    val openAt: MessageRef?
        get() =
            openAtMessageId?.let { id ->
                MessageKind.entries
                    .firstOrNull { it.name == openAtMessageKind }
                    ?.let { kind -> MessageRef(id = id, kind = kind) }
            }
}

/**
 * A message to somebody who is not already a thread (docs/03 §3.4). Both
 * arguments are nullable: the user starting one from the inbox supplies
 * neither, and a `SENDTO` may carry a recipient, a body, or both (FR-M8).
 *
 * Since step 1.7b there is a fourth way in -- [forwarding] -- and it is the
 * only one that supplies a body and deliberately no address.
 */
@Serializable
internal data class Compose(
    val address: String? = null,
    val body: String? = null,
) {
    internal companion object {
        /**
         * Forwarding [message]: its words, and nobody to send them to yet
         * (FR-M18, **TC-FWD-01**).
         *
         * A named function rather than a `Compose(body = ...)` written inline
         * at the one call site, because all three of TC-FWD-01's claims are
         * decided in these two arguments and this is the layer that decides
         * them -- so it is the layer the test calls (1.6a's lesson about a
         * guard that only an outer layer is ever asked about).
         *
         * **The body is the body.** Not "Fwd: " and the body, not the sender
         * and a colon in front of it, not a quote marker, not a time. A
         * forwarded message is the message; anything added is this app putting
         * words in the user's mouth, and they cannot take them out again
         * without editing the draft.
         *
         * **The address is null, and that is the feature, not an omission.**
         * Forwarding *is* choosing a new recipient -- the composer opens with
         * an empty recipient box and the user fills it in. Carrying
         * `message.address` here would pre-fill the person the message came
         * from, so the obvious gesture (type nothing, press send) would send
         * their own message back to them.
         *
         * Nothing is written. The row appears when the user sends from the
         * composer, addressed to whoever they chose, and the provider threads
         * it on that address -- which is why the thread it was forwarded *from*
         * is untouched by any of this.
         */
        fun forwarding(message: Message): Compose = Compose(address = null, body = message.body)
    }
}

/**
 * Searching every message (docs/03 §3.4, step 1.6a).
 *
 * The query is an argument because that section says so, and because the second
 * way into this screen -- a sender's name, tapped in a thread -- needs no new
 * plumbing when it arrives. The inbox's magnifying glass supplies none.
 */
@Serializable
internal data class Search(
    val query: String? = null,
)

/**
 * The Blocked folder (FR-M12, step 1.6d). No arguments: it is the whole blocked
 * set, and there is only ever one of it.
 */
@Serializable
internal data object Blocked

/** The Backup screen (FR-B1, step 2.7a). */
@Serializable
internal data object Backup

/**
 * Settings (step 1.8). No arguments, for the reason [Blocked] has none: it is
 * the whole screen and there is only ever one of it.
 *
 * **Nothing in the app navigates here yet.** The way in is an item in the
 * inbox's overflow beside Blocked, and `feature:inbox` is being rewritten by
 * step 1.7d in parallel -- so the item is that step's one line to add rather
 * than a merge conflict in a file two steps are editing (docs/06 §1.8). The
 * route is registered because the destination exists and is tested; the
 * alternative, holding it back, is what left `Blocked` as a comment in this file
 * for four steps.
 */
@Serializable
internal data object Settings

/** The Scheduled screen (FR-M21, step 2.6b): the messages waiting to go, and there is only ever one of it. */
@Serializable
internal data object Scheduled

/** The Archived folder (FR-M15, step 2.5a): the whole archive, and there is only ever one of it. */
@Serializable
internal data object Archived

/**
 * The single activity's navigation graph (docs/03 §3.4), with the type-safe
 * routes that section specifies.
 *
 * [openConversation] is the thread a notification tap asked for, which is a
 * parameter rather than something read from the intent here so that the one
 * place that knows the intent's shape is [app.smsorganizer.MainActivity].
 *
 * Only the destinations that exist are here. `Blocked` joined in step 1.6d and
 * [Settings] in 1.8, so this graph never offers a route to a screen that has not
 * been written.
 */
@Composable
internal fun SmsOrganizerNavHost(
    container: AppContainer,
    openConversation: Long?,
    onConversationOpened: () -> Unit,
    openScheduled: Boolean,
    onScheduledOpened: () -> Unit,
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

    LaunchedEffect(openScheduled) {
        if (openScheduled) {
            // A notification about a message that did not go: back leaves for the inbox, as the conversation does.
            navController.navigate(Scheduled) {
                popUpTo<Inbox>()
                launchSingleTop = true
            }
            onScheduledOpened()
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
        searchDestination(container, navController)
        blockedDestination(container, navController)
        archivedDestination(container, navController)
        scheduledDestination(container, navController)
        settingsDestination(container, navController)
        backupDestination(container, navController)
    }
}

/** The conversation list, and the two ways out of it. */
private fun NavGraphBuilder.inboxDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Inbox> {
    val viewModel: InboxViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        InboxViewModel(
                            container.observeInbox,
                            container.deleteConversation,
                            container.deleteWindow,
                            container.markConversationRead,
                            container.markConversationUnread,
                            container.markAllRead,
                            container.moveConversation,
                            container.pinConversation,
                            container.muteConversation,
                            container.archiveConversation,
                            container.scanProgress,
                        )
                    }
                },
        )

    InboxRoute(
        viewModel = viewModel,
        onOpenConversation = { threadId -> navController.navigate(Conversation(threadId)) },
        onComposeNew = { navController.navigate(Compose()) },
        onSearch = { navController.navigate(Search()) },
        onOpenBlocked = { navController.navigate(Blocked) },
        onOpenSettings = { navController.navigate(Settings) },
        onOpenArchived = { navController.navigate(Archived) },
        onOpenScheduled = { navController.navigate(Scheduled) },
    )
}

private fun NavGraphBuilder.conversationDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Conversation> { entry ->
    val route = entry.toRoute<Conversation>()
    val threadId = route.threadId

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
                            blockSender = container.blockSender,
                            blockImpact = { address ->
                                container.autoClean.blockImpact(
                                    address,
                                    container.settingsRepository.autoClean.first(),
                                )
                            },
                            deleteMessages = container.deleteMessages,
                            markRead = container.markRead,
                            markUnread = container.markUnread,
                            probe = 0,
                            markConversationRead = container.markConversationRead,
                            simRepository = container.simRepository,
                            explainCategory = container.explainCategory,
                            pinConversation = container.pinConversation,
                            muteConversation = container.muteConversation,
                            scheduleMessage = container.scheduleMessage,
                            archiveConversation = container.archiveConversation,
                            threadId = threadId,
                        )
                    }
                },
        )

    ConversationRoute(
        viewModel = viewModel,
        onBack = { navController.popBackStack() },
        // Blocking a sender takes the thread out of the inbox (FR-M12), so the
        // screen it was opened from is a screen the thread is no longer on.
        // Popping is the same thing Back does: whatever the thread was reached
        // from -- the inbox, a search result, the Blocked folder itself -- is
        // where the user goes, and each of those re-reads its own list.
        onSenderBlocked = { navController.popBackStack() },
        // Not popped to: back out of a composer the user opened by mistake and
        // the thread they were reading is still there. Sending from it then
        // pops to the inbox the way every other send from the composer does.
        onForward = { message -> navController.navigate(Compose.forwarding(message)) },
        openAt = route.openAt,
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
                            scheduleMessage = container.scheduleMessage,
                            contacts = container.contactRepository,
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

/**
 * The Blocked folder (FR-M12, step 1.6d): the conversations the inbox is
 * hiding, and the only way back out of a block.
 *
 * A blocked thread opens like any other -- blocking hid the conversation, it
 * did not delete the messages -- and the thread is not popped to, because the
 * folder is usually more than one row to deal with.
 */
private fun NavGraphBuilder.blockedDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Blocked> {
    val viewModel: BlockedViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        BlockedViewModel(
                            observeBlocked = container.observeBlocked,
                            unblockSenders = container.unblockSenders,
                        )
                    }
                },
        )

    BlockedRoute(
        viewModel = viewModel,
        onOpenConversation = { threadId -> navController.navigate(Conversation(threadId)) },
        onBack = { navController.popBackStack() },
    )
}

/**
 * The Archived folder (FR-M15, step 2.5a): what the user archived, with the swipe back out. An
 * archived thread opens like any other, and the folder is not popped to for the reason
 * [blockedDestination] gives.
 */
private fun NavGraphBuilder.archivedDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Archived> {
    val viewModel: ArchivedViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer { ArchivedViewModel(container.observeArchived, container.archiveConversation) }
                },
        )

    ArchivedRoute(
        viewModel = viewModel,
        onBack = { navController.popBackStack() },
        onOpenConversation = { threadId -> navController.navigate(Conversation(threadId)) },
    )
}

/**
 * The Scheduled screen (FR-M21, step 2.6b): what is waiting to go, with edit and cancel. Not popped to from anywhere
 * else:
 * it is reached from the inbox's overflow and left with Back.
 */
private fun NavGraphBuilder.scheduledDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Scheduled> {
    val viewModel: ScheduledViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        ScheduledViewModel(
                            container.observeScheduled,
                            container.scheduleMessage,
                            container.sendScheduledNow,
                            container.discardScheduled,
                            container.simRepository,
                        )
                    }
                },
        )

    ScheduledRoute(viewModel = viewModel, onBack = { navController.popBackStack() })
}

/**
 * Settings (FR-U1, step 1.8): the screen the preferences of later steps go into,
 * and the one phase 1 has.
 *
 * It takes nothing out of the container but [AppContainer.settingsRepository],
 * and the theme it sets is applied by `SmsOrganizerAppTheme` above this whole
 * graph rather than by anything here -- which is why choosing Dark recolours the
 * screen behind this one as well as this one.
 */
private fun NavGraphBuilder.settingsDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Settings> {
    val viewModel: SettingsViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        SettingsViewModel(
                            container.settingsRepository,
                            container.autoClean::preview,
                            container.notificationCapability,
                            container::canReadContacts,
                            container::cleanNow,
                        )
                    }
                },
        )

    // FR-S12: out of the app entirely, to the screen that owns the channel. Built here because
    // `:app` is the only module that may see both the channel ids and a `Context`.
    val context = LocalContext.current
    SettingsRoute(
        viewModel = viewModel,
        onBack = { navController.popBackStack() },
        onOpenBackup = { navController.navigate(Backup) },
        onOpenSystemNotificationSettings = { channel -> openSystemNotificationSettings(context, channel) },
    )
}

/** Backup (FR-B1, step 2.7a): export the text messages to a file the user chooses. */
private fun NavGraphBuilder.backupDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Backup> {
    val viewModel: BackupViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        BackupViewModel(
                            exportMessages = container.exportMessages,
                            importMessages = container.importMessages,
                            isDefaultSmsApp = container.defaultSmsApp::isDefaultSmsApp,
                            autoCleanOn = {
                                container.settingsRepository.autoClean
                                    .first()
                                    .anyEnabled
                            },
                            cipher = container.backupCipher,
                        )
                    }
                },
        )

    BackupRoute(viewModel = viewModel, onBack = { navController.popBackStack() })
}

/**
 * Search (FR-M11), and the one thing it does: open a thread at the message that
 * matched (TC-SRCH-01).
 *
 * The result's thread is not popped to: back from the thread returns to the
 * results, because a search is usually more than one message to look at.
 */
private fun NavGraphBuilder.searchDestination(
    container: AppContainer,
    navController: NavHostController,
) = composable<Search> { entry ->
    val query = entry.toRoute<Search>().query

    val viewModel: SearchViewModel =
        viewModel(
            factory =
                viewModelFactory {
                    initializer {
                        SearchViewModel(search = container.search, initialQuery = query.orEmpty())
                    }
                },
        )

    SearchRoute(
        viewModel = viewModel,
        onOpenResult = { threadId, openAt ->
            navController.navigate(
                Conversation(
                    threadId = threadId,
                    openAtMessageId = openAt.id,
                    openAtMessageKind = openAt.kind.name,
                ),
            )
        },
        onBack = { navController.popBackStack() },
    )
}
