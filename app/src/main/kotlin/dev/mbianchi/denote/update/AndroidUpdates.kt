package dev.mbianchi.denote.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.mbianchi.denote.BuildConfig
import dev.mbianchi.denote.DenoteApplication
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

private const val TAG = "DenoteUpdate"

private val appIsVisible: Boolean
    get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

class GitHubReleases : ReleaseSource {
    override fun latest(): String = open(BuildConfig.UPDATE_FEED).use { input ->
        val body = ByteArray(MAX_FEED_BYTES)
        var length = 0
        while (true) {
            if (length == body.size) throw IOException("The release description is too large")
            val read = input.read(body, length, body.size - length)
            if (read < 0) break
            length += read
        }
        body.decodeToString(endIndex = length)
    }

    override fun open(url: String): InputStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", "Denote-Android")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("GitHub answered with status $status")
        }
        return connection.inputStream
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val MAX_FEED_BYTES = 1024 * 1024
    }
}

class PreferencesUpdateMemory(context: Context) : UpdateMemory {
    private val preferences = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    override var skippedVersion: String?
        get() = preferences.getString(SKIPPED, null)
        set(value) = preferences.edit { putString(SKIPPED, value) }

    private companion object {
        const val SKIPPED = "skipped-version"
    }
}

class AndroidApkInstaller(private val context: Context) : ApkInstaller {
    override val allowed: Boolean get() = context.packageManager.canRequestPackageInstalls()

    override val silent: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    override suspend fun install(size: Long, write: suspend (OutputStream) -> Unit) {
        val installer = context.packageManager.packageInstaller
        // Left over from an attempt that was interrupted.
        installer.mySessions.forEach { abandon(it.sessionId) }
        val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(parameters)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("denote.apk", 0, size).use { output ->
                    write(output)
                    session.fsync(output)
                }
                session.commit(result(id).intentSender)
            }
        } catch (error: Throwable) {
            abandon(id)
            throw error
        }
    }

    private fun abandon(session: Int) {
        try {
            context.packageManager.packageInstaller.abandonSession(session)
        } catch (error: SecurityException) {
            // Android already closed it.
            Log.i(TAG, "Install session $session is gone", error)
        }
    }

    private fun result(session: Int): PendingIntent {
        // Android adds the result to the intent, so it has to be mutable.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            session,
            Intent(context, InstallResultReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable,
        )
    }
}

/** Receives what Android did with an update. After a success the app is simply restarted. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as DenoteApplication).container
        val updater = container.updater
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Log.i(TAG, "The update is installed")
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (appIsVisible && confirm != null) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    // The user may leave Android's question unanswered.
                    updater.failed(null)
                } else {
                    Log.i(TAG, "Android wants the user to confirm the update")
                    updater.waitForUser()
                    updater.state.value.available?.let { container.notifier.updateReady(it.version) }
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.failed(null)
            else -> {
                Log.w(TAG, "Android refused the update with status $status: $message")
                updater.waitForUser()
                updater.failed("Android could not install the update${message?.let { ": $it" }.orEmpty()}")
            }
        }
    }
}

internal fun isMetered(context: Context) = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

/** Keeps the app up to date while nobody is using it. */
class UpdateScheduler(private val context: Context) {
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Twice a day. Safe to call on every start. */
    fun keepChecking() {
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS).setConstraints(online).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("denote-update-daily", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Installs a found update shortly after the user left the app. */
    fun installSoon() {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(online)
            .setInitialDelay(1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("denote-update-soon", ExistingWorkPolicy.REPLACE, request)
    }
}

class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as DenoteApplication).container
        val updater = container.updater
        if (!updater.check()) return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        // Mobile data is the user's to spend.
        if (updater.state.value.available == null || isMetered(applicationContext) || !updater.fetch()) return Result.success()
        // Installing ends the app. The card in the app offers the update while it is on screen.
        if (appIsVisible) return Result.success()
        if (updater.installsItself) updater.install()
        val state = updater.state.value
        // After an install that Android accepted, the app has ended or its receiver takes over.
        if (!state.installing) state.available?.let { container.notifier.updateReady(it.version) }
        return Result.success()
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
