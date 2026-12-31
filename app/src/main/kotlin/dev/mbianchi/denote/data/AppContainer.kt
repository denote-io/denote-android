package dev.mbianchi.denote.data

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.mbianchi.denote.BuildConfig
import dev.mbianchi.denote.bridge.DenoteBridge
import dev.mbianchi.denote.bridge.JsonDenoteBridge
import dev.mbianchi.denote.bridge.NativeBridge
import dev.mbianchi.denote.update.AndroidApkInstaller
import dev.mbianchi.denote.update.GitHubReleases
import dev.mbianchi.denote.update.PreferencesUpdateMemory
import dev.mbianchi.denote.update.UpdateScheduler
import dev.mbianchi.denote.update.Updater
import dev.mbianchi.denote.update.isMetered
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Process-wide dependencies. The Rust core opens once, off the main thread. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val opened = scope.async {
        val bridge = JsonDenoteBridge(NativeBridge::call)
        try {
            NativeBridge.attach(appContext)
            bridge.initialize(
                dataDir = File(appContext.filesDir, "data").path,
                vaultsDir = File(appContext.filesDir, "vaults").path,
                secretKey = SecretKeyStore(File(appContext.filesDir, "sync-key.bin")).loadOrCreate(),
                appVersion = BuildConfig.VERSION_NAME,
            )
        } catch (error: Exception) {
            Log.e(TAG, "Unable to open the Denote core", error)
            throw error
        }
        bridge
    }

    val syncScheduler = SyncScheduler(appContext)

    val linkMemory = PreferencesLinkMemory(appContext)

    val macAddress = MacAddress(PreferencesMacMemory(appContext))

    val notifier = Notifier(appContext)

    val updater = Updater(
        installed = BuildConfig.VERSION_NAME,
        downloads = BuildConfig.UPDATE_DOWNLOADS,
        source = GitHubReleases(),
        installer = AndroidApkInstaller(appContext),
        memory = PreferencesUpdateMemory(appContext),
        folder = File(appContext.cacheDir, "updates"),
    )
    private val updateScheduler = UpdateScheduler(appContext)

    /** Debug builds have another signature, so a release cannot replace them. */
    fun keepUpdated() {
        if (BuildConfig.DEBUG) return
        updateScheduler.keepChecking()
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    scope.launch {
                        if (updater.state.value.available == null) updater.check()
                        if (!updater.state.value.downloaded && !isMetered(appContext)) updater.fetch()
                    }
                }

                override fun onStop(owner: LifecycleOwner) {
                    if (updater.installsItself) updateScheduler.installSoon()
                }
            },
        )
    }

    /** Installs the found update for the user who asked for it. */
    fun installUpdate() {
        scope.launch {
            // Opened from the notification after Android had closed the app.
            if (updater.state.value.available == null) updater.check()
            if (updater.allowed) updater.install()
        }
    }

    /** The opened core. Throws when it could not be opened. */
    suspend fun bridge(): DenoteBridge = opened.await()

    private companion object {
        const val TAG = "Denote"
    }
}
