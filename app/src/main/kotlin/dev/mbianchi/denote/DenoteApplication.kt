package dev.mbianchi.denote

import android.app.Application
import dev.mbianchi.denote.data.AppContainer

class DenoteApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannels()
        container.syncScheduler.keepPeriodic()
        container.keepUpdated()
    }
}
