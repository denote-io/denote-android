package dev.mbianchi.denote.update

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

data class UpdateState(
    val available: Release? = null,
    val installing: Boolean = false,
    val error: String? = null,
)

/** Where releases come from. */
interface ReleaseSource {
    /** GitHub's JSON for the latest release. */
    fun latest(): String
    fun open(url: String): InputStream
}

/** Hands an APK to Android. */
interface ApkInstaller {
    /** Whether the user allowed this app to install apps. */
    val allowed: Boolean

    /** Whether Android may install an update without asking each time. */
    val silent: Boolean

    /** Asks Android to install what [write] writes. Nothing is installed when it throws. */
    suspend fun install(size: Long, write: suspend (OutputStream) -> Unit)
}

/** Remembers the version that could not be installed in the background, so it is not downloaded every day. */
interface UpdateMemory {
    var skippedVersion: String?
}

/**
 * Finds and installs new versions of this app. The APK is checked against the
 * SHA-256 GitHub reports; Android itself refuses one signed with another key.
 */
class Updater(
    private val installed: String,
    private val downloads: String,
    private val source: ReleaseSource,
    private val installer: ApkInstaller,
    private val memory: UpdateMemory,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val busy = Mutex()

    val allowed: Boolean get() = installer.allowed

    /** Whether the found update can be installed without the user. */
    val installsItself: Boolean
        get() = installer.allowed && installer.silent &&
            _state.value.available.let { it != null && it.version != memory.skippedVersion }

    /** Looks for a new version. Returns false when that failed, which is only logged: the next check tries again. */
    suspend fun check(): Boolean = try {
        val release = withContext(dispatcher) { parseRelease(source.latest(), installed, downloads) }
        _state.update { it.copy(available = release) }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(TAG, "Unable to check for updates", error)
        false
    }

    /** Installs the found update. Android ends the app when that succeeds. */
    suspend fun install() {
        val release = _state.value.available ?: return
        if (!busy.tryLock()) return
        _state.update { it.copy(installing = true, error = null) }
        try {
            withContext(dispatcher) {
                installer.install(release.size) { output -> download(release, output) }
            }
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(installing = false) }
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Unable to install version ${release.version}", error)
            failed("The update failed: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            busy.unlock()
        }
    }

    private suspend fun download(release: Release, output: OutputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var received = 0L
        source.open(release.url).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                received += read
                if (received > release.size) break
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (received != release.size || actual != release.sha256) {
            throw IOException("the download is damaged")
        }
    }

    /** Android did not install the update. [message] is null when the user declined. */
    fun failed(message: String?) = _state.update { it.copy(installing = false, error = message) }

    /** A background install did not go through, so this version waits for the user. */
    fun waitForUser() {
        memory.skippedVersion = _state.value.available?.version
        failed(null)
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private companion object {
        const val TAG = "DenoteUpdate"
    }
}
