package dev.mbianchi.denote.bridge

/** A failure the Rust core reported. [kind] is stable; [message] is ready to show. */
class BridgeException(val kind: String, override val message: String) : Exception(message) {
    val isConflict: Boolean get() = kind == "conflict"
}

/** Everything the app asks of the shared Denote core. */
interface DenoteBridge {
    suspend fun events(): EventCounters

    suspend fun vaults(): List<VaultInfo>
    suspend fun createVault(name: String): VaultInfo

    suspend fun entries(vault: String): List<Entry>
    suspend fun read(vault: String, path: String): Note
    suspend fun write(vault: String, path: String, content: String, expectedRevision: String?): Note
    suspend fun createNote(vault: String, path: String, content: String): Note
    suspend fun createFolder(vault: String, path: String)
    suspend fun rename(vault: String, from: String, to: String)
    suspend fun trash(vault: String, path: String)
    suspend fun search(vault: String, query: String): List<SearchHit>
    suspend fun appendDaily(vault: String, date: String, text: String): Note

    suspend fun syncStatus(): SyncStatus
    suspend fun syncConfigure(request: SyncSetupRequest): SyncStatus

    /** Joins sync with the QR code a computer shows. */
    suspend fun syncPair(code: String, deviceName: String): SyncStatus
    suspend fun syncUnlock(passphrase: String, remember: Boolean): SyncStatus
    suspend fun syncRun(): SyncStatus
    suspend fun syncCancel()
    suspend fun syncSetOptions(options: SyncOptions): SyncStatus
    suspend fun syncEnrollVault(scopeId: String): SyncStatus
    suspend fun syncDownloadVault(syncId: String, name: String): SyncStatus
    suspend fun syncStopVault(syncId: String): SyncStatus
    suspend fun syncConfirmDeletions(syncId: String): SyncStatus
    suspend fun syncResolve(conflictId: String, choice: ConflictChoice): SyncStatus
    suspend fun syncDisconnect(): SyncStatus
}
