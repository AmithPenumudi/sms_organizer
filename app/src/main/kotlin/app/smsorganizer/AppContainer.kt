package app.smsorganizer

import android.app.Application
import app.smsorganizer.core.data.PhoneLookupContactRepository
import app.smsorganizer.core.data.TelephonyMessageRepository
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.notifications.SystemNotifier
import app.smsorganizer.core.telephony.PlatformDefaultSmsAppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency injection: one container, created once in
 * [SmsOrganizerApp.onCreate] (ADR-0003, docs/03 §3.2). ViewModels get what they
 * need through a `viewModelFactory`; receivers and workers reach it through
 * `(context.applicationContext as SmsOrganizerApp).container`.
 *
 * It grows one step at a time: the rest of the graph docs/03 §3.2 sketches --
 * database, classifier, the sending and receiving use cases -- arrives with the
 * steps that first need it, so this file never claims a wiring that does not
 * exist.
 */
class AppContainer(
    application: Application,
) {
    /**
     * Typed as the implementation, not as `DefaultSmsAppRepository`, because the
     * composition root is the one place that may know a concrete type and
     * [MainActivity] needs [PlatformDefaultSmsAppRepository.createRequestRoleIntent],
     * which cannot be on the domain interface: `Intent` is Android and that
     * interface lives in a pure-Kotlin module (docs/03 §1). Everything else is
     * handed the interface.
     */
    val defaultSmsApp: PlatformDefaultSmsAppRepository by lazy {
        PlatformDefaultSmsAppRepository(application)
    }

    /**
     * Null in every build that ships. The `benchmark` build type supplies
     * in-memory repositories here so it can measure a list of 10,000 without
     * writing anything into the phone's real SMS store (ADR-0006).
     */
    private val overrides: RepositoryOverrides? by lazy { repositoryOverrides() }

    /** True only in the benchmark build; see [RepositoryOverrides]. */
    val showsInboxWithoutRole: Boolean get() = overrides?.showsInboxWithoutRole == true

    private val messageRepository: MessageRepository by lazy {
        overrides?.messages ?: TelephonyMessageRepository(application.contentResolver, Dispatchers.IO)
    }

    private val contactRepository: ContactRepository by lazy {
        overrides?.contacts ?: PhoneLookupContactRepository(application.contentResolver, Dispatchers.IO)
    }

    /**
     * Both repositories are private: the inbox needs the use case, not the
     * repositories, and keeping them in here is what stops a screen from
     * reaching past it later.
     *
     * `Dispatchers.IO` is named here rather than injected because this is the
     * composition root, which is the one place allowed to know it. The
     * `AppDispatchers` holder docs/03 §3.2 sketches arrives when something other
     * than a test needs to swap it.
     */
    val observeInbox: ObserveInbox by lazy { ObserveInbox(messageRepository, contactRepository) }

    val observeConversation: ObserveConversation by lazy {
        ObserveConversation(messageRepository, contactRepository)
    }

    /**
     * For work that must outlive the thing that started it: a broadcast
     * receiver's own lifetime ends when `onReceive` returns, and a notification
     * action's write has to survive that (docs/02 §5).
     *
     * `SupervisorJob` so one failed action does not cancel the next: the
     * children here are unrelated pieces of work that happen to share a
     * lifetime, not steps of one task.
     */
    val applicationScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    val notifier: Notifier by lazy { SystemNotifier(application) }

    val markConversationRead: MarkConversationRead by lazy {
        MarkConversationRead(messageRepository, notifier)
    }
}
