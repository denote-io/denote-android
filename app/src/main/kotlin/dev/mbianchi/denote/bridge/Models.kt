package dev.mbianchi.denote.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class VaultInfo(
    val scopeId: String,
    val name: String,
    val path: String,
    val encrypted: Boolean,
)

@Serializable
data class Entry(
    val path: String,
    val name: String,
    val isFolder: Boolean,
    val modifiedMs: Long,
    val size: Long,
) {
    val parent: String get() = path.substringBeforeLast('/', "")
    val isText: Boolean
        get() = !isFolder && TEXT_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }

}

private val TEXT_EXTENSIONS = listOf(".md", ".markdown", ".txt")

@Serializable
data class Note(val path: String, val content: String, val revision: String)

@Serializable
data class SearchHit(val path: String, val line: Int, val snippet: String)

@Serializable
data class EventCounters(val status: Long = 0, val applied: Long = 0)

@Serializable
enum class SyncState {
    @SerialName("not-configured") NOT_CONFIGURED,
    @SerialName("needs-passphrase") NEEDS_PASSPHRASE,
    @SerialName("idle") IDLE,
    @SerialName("running") RUNNING,
    @SerialName("paused") PAUSED,
    @SerialName("error") ERROR,
}

@Serializable
enum class VaultSyncState {
    @SerialName("synced") SYNCED,
    @SerialName("not-enrolled") NOT_ENROLLED,
    @SerialName("pending-mapping") PENDING_MAPPING,
    @SerialName("skipped") SKIPPED,
    @SerialName("paused-conflict") PAUSED_CONFLICT,
    @SerialName("paused-encryption") PAUSED_ENCRYPTION,
    @SerialName("paused-deletions") PAUSED_DELETIONS,
    @SerialName("unavailable") UNAVAILABLE,
}

@Serializable
data class SyncOptions(
    val intervalMinutes: Int = 15,
    val paused: Boolean = false,
    val syncHistory: Boolean = true,
    val syncPreferences: Boolean = true,
    val syncPluginData: Boolean = true,
)

@Serializable
data class SyncBackendView(val kind: String, val label: String) {
    /** The store is on a computer reached over the local network. */
    val isPairedComputer: Boolean get() = kind == "paired-device"
}

@Serializable
data class SyncProgress(val phase: String, val done: Int, val total: Int)

@Serializable
data class SyncLastRun(
    val finishedAt: String,
    val ok: Boolean,
    val message: String,
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val applied: Int = 0,
    val conflicts: Int = 0,
    val skipped: List<String> = emptyList(),
)

@Serializable
data class SyncDevice(val writerId: String, val name: String, val removed: Boolean = false)

@Serializable
data class SyncDeviceEntry(
    val writerId: String,
    val name: String,
    val lastSeenAt: String? = null,
    val retired: Boolean = false,
    val isSelf: Boolean = false,
)

@Serializable
data class SyncVault(
    val syncId: String? = null,
    val name: String,
    val scopeId: String? = null,
    val path: String? = null,
    val state: VaultSyncState,
    val message: String? = null,
)

@Serializable
data class SyncConflict(
    val id: String,
    val kind: String,
    val key: String? = null,
    val localSummary: String,
    val remoteSummary: String,
    val remoteDevice: String,
    val detectedAt: String,
)

@Serializable
data class SyncStatus(
    val state: SyncState = SyncState.NOT_CONFIGURED,
    val backend: SyncBackendView? = null,
    val rememberPassphrase: Boolean = false,
    val options: SyncOptions = SyncOptions(),
    val progress: SyncProgress? = null,
    val lastRun: SyncLastRun? = null,
    val device: SyncDevice? = null,
    val devices: List<SyncDeviceEntry> = emptyList(),
    val vaults: List<SyncVault> = emptyList(),
    val conflicts: List<SyncConflict> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** Storage the phone can reach over HTTPS. Folder and Git storage stay desktop-only. */
@Serializable
sealed interface SyncBackendRequest {
    @Serializable
    @SerialName("webdav")
    data class WebDav(val url: String, val username: String, val password: String) : SyncBackendRequest

    @Serializable
    @SerialName("s3")
    data class S3(
        val endpoint: String,
        val region: String,
        val bucket: String,
        val prefix: String,
        val pathStyle: Boolean,
        val accessKeyId: String,
        val secretAccessKey: String,
    ) : SyncBackendRequest
}

@Serializable
enum class SetupMode {
    @SerialName("create") CREATE,
    @SerialName("join") JOIN,
}

@Serializable
data class SyncSetupRequest(
    val mode: SetupMode,
    val deviceName: String,
    val passphrase: String,
    val rememberPassphrase: Boolean,
    val backend: SyncBackendRequest,
)

enum class ConflictChoice(val wire: String) { LOCAL("local"), REMOTE("remote") }
