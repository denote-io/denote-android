package dev.mbianchi.denote.data

import android.content.Context
import android.util.Log
import dev.mbianchi.denote.BuildConfig
import dev.mbianchi.denote.bridge.DenoteBridge
import dev.mbianchi.denote.bridge.JsonDenoteBridge
import dev.mbianchi.denote.bridge.NativeBridge
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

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

    /** The opened core. Throws when it could not be opened. */
    suspend fun bridge(): DenoteBridge = opened.await()

    private companion object {
        const val TAG = "Denote"
    }
}
