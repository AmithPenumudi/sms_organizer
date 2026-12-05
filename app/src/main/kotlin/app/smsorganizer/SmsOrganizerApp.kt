package app.smsorganizer

import android.app.Application
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.notifications.MessageChannel
import app.smsorganizer.core.notifications.NotificationActionHost
import kotlinx.coroutines.CoroutineScope

/**
 * Owns the [AppContainer] for the life of the process (docs/03 §3.2). Receivers
 * and workers run with no activity alive, so the graph has to hang off the
 * `Application` rather than off a screen.
 *
 * It implements [NotificationActionHost] because Android builds a manifest
 * receiver itself, with no arguments, and `core:notifications` cannot name this
 * class -- it may depend on `core:model` and `core:domain` and nothing else
 * (docs/03 §1). So the receiver asks the `Application` for its work through an
 * interface the notifications module declares.
 */
class SmsOrganizerApp :
    Application(),
    NotificationActionHost {
    lateinit var container: AppContainer
        private set

    override val markConversationRead: MarkConversationRead get() = container.markConversationRead

    override val applicationScope: CoroutineScope get() = container.applicationScope

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Here rather than at the first notification, so the five channels are
        // in Android's Settings for the user to configure before any message
        // arrives (docs/02 §3.4). Idempotent, and the notifier creates them
        // again anyway: a notification posted to a channel that does not exist
        // is dropped without a word, which is not a failure worth risking on
        // one call site.
        MessageChannel.createAll(this)
    }
}
