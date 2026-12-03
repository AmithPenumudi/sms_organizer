package app.smsorganizer

import android.app.Application

/**
 * Owns the [AppContainer] for the life of the process (docs/03 §3.2). Receivers
 * and workers run with no activity alive, so the graph has to hang off the
 * `Application` rather than off a screen.
 */
class SmsOrganizerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
