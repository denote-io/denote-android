package dev.mbianchi.denote.data

import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.mbianchi.denote.DenoteApplication
import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.bridge.SyncState
import java.util.concurrent.TimeUnit

/**
 * Runs sync when the phone has a connection, including while the app is
 * closed. Edits made offline wait in the vault; the queued work runs as soon
 * as Android reports a network again.
 */
class SyncScheduler(private val context: Context) {
    // Any network counts, also one without internet: a paired computer may be on it.
    private val online = Constraints.Builder()
        .setRequiredNetworkRequest(
            NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
            NetworkType.CONNECTED,
        )
        .build()

    /** Keeps a periodic background sync alive. Safe to call on every start. */
    fun keepPeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(online)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Syncs once, now or when the connection returns. */
    fun syncSoon() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelAll() {
        WorkManager.getInstance(context).run {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(SOON)
        }
    }

    private companion object {
        const val PERIODIC = "denote-sync-periodic"
        const val SOON = "denote-sync-soon"
        const val PERIOD_MINUTES = 15L
        const val BACKOFF_SECONDS = 30L
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val container = (applicationContext as DenoteApplication).container
            val bridge = container.bridge()
            when (bridge.syncStatus().state) {
                // Nothing to do until the user sets sync up, unlocks it, or resumes it.
                SyncState.NOT_CONFIGURED, SyncState.NEEDS_PASSPHRASE, SyncState.PAUSED -> Result.success()
                else -> {
                    val status = bridge.syncRun()
                    container.notifier.conflicts(status.conflicts.map { it.id }.toSet())
                    // A paired computer is often off or elsewhere; the periodic sync looks for it again.
                    val retry = status.lastRun?.ok == false && status.backend?.isPairedComputer != true
                    if (retry) Result.retry() else Result.success()
                }
            }
        } catch (error: BridgeException) {
            Log.w(TAG, "Background sync failed: ${error.message}")
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        } catch (error: Exception) {
            Log.e(TAG, "Background sync could not start", error)
            Result.failure()
        }
    }

    private companion object {
        const val TAG = "DenoteSync"
        const val MAX_ATTEMPTS = 5
    }
}
