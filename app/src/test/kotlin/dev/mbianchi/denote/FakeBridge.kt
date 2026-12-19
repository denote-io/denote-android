package dev.mbianchi.denote

import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.bridge.ConflictChoice
import dev.mbianchi.denote.bridge.DenoteBridge
import dev.mbianchi.denote.bridge.Entry
import dev.mbianchi.denote.bridge.EventCounters
import dev.mbianchi.denote.bridge.Note
import dev.mbianchi.denote.bridge.SearchHit
import dev.mbianchi.denote.bridge.SyncBackendView
import dev.mbianchi.denote.bridge.SyncOptions
import dev.mbianchi.denote.bridge.SyncSetupRequest
import dev.mbianchi.denote.bridge.SyncState
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.SyncVault
import dev.mbianchi.denote.bridge.VaultInfo
import dev.mbianchi.denote.bridge.VaultSyncState

/** An in-memory core with synthetic data. Revisions are a per-file counter. */
class FakeBridge : DenoteBridge {
    val files = sortedMapOf<String, String>()
    val folders = sortedSetOf<String>()
    val vaults = mutableListOf<VaultInfo>()
    val calls = mutableListOf<String>()
    var status = SyncStatus()
    var applied = 0L
    var failNext: BridgeException? = null
    private val revisions = mutableMapOf<String, Int>()

    /** Changes a file the way a sync cycle would. */
    fun syncWrites(path: String, content: String) {
        files[path] = content
        revisions[path] = revision(path) + 1
        applied++
    }

    private fun revision(path: String) = revisions[path] ?: 0

    private fun note(path: String) = Note(path, files.getValue(path), "r${revision(path)}")

    private fun record(call: String) {
        calls += call
        failNext?.let {
            failNext = null
            throw it
        }
    }

    override suspend fun events() = EventCounters(applied = applied)

    override suspend fun vaults(): List<VaultInfo> {
        record("vaults")
        return vaults.toList()
    }

    override suspend fun createVault(name: String): VaultInfo {
        record("createVault:$name")
        return VaultInfo("scope-$name", name, "/vaults/$name", encrypted = false).also(vaults::add)
    }

    override suspend fun entries(vault: String): List<Entry> {
        record("entries")
        return folders.map { Entry(it, it.substringAfterLast('/'), true, 0, 0) } +
            files.map { (path, text) -> Entry(path, path.substringAfterLast('/'), false, 0, text.length.toLong()) }
    }

    override suspend fun read(vault: String, path: String): Note {
        record("read:$path")
        if (path !in files) throw BridgeException("not-found", "The note does not exist")
        return note(path)
    }

    override suspend fun write(vault: String, path: String, content: String, expectedRevision: String?): Note {
        record("write:$path")
        if (expectedRevision != null && expectedRevision != "r${revision(path)}") {
            throw BridgeException("conflict", "The note changed on disk")
        }
        files[path] = content
        revisions[path] = revision(path) + 1
        return note(path)
    }

    override suspend fun createNote(vault: String, path: String, content: String): Note {
        record("createNote:$path")
        if (path in files) throw BridgeException("conflict", "A file with that name already exists")
        files[path] = content
        return note(path)
    }

    override suspend fun createFolder(vault: String, path: String) {
        record("createFolder:$path")
        folders += path
    }

    override suspend fun rename(vault: String, from: String, to: String) {
        record("rename:$from>$to")
        files.remove(from)?.let { files[to] = it }
    }

    override suspend fun trash(vault: String, path: String) {
        record("trash:$path")
        files.remove(path)
        folders.remove(path)
    }

    override suspend fun search(vault: String, query: String): List<SearchHit> {
        record("search:$query")
        return files.filter { query in it.value }.map { SearchHit(it.key, 1, it.value) }
    }

    override suspend fun appendDaily(vault: String, date: String, text: String): Note {
        record("appendDaily:$date")
        val path = "Daily/$date.md"
        files[path] = files[path].orEmpty() + text + "\n"
        return note(path)
    }

    override suspend fun syncStatus() = status

    override suspend fun syncConfigure(request: SyncSetupRequest): SyncStatus {
        record("syncConfigure:${request.mode}")
        status = status.copy(state = SyncState.IDLE, backend = SyncBackendView("webdav", "WebDAV"))
        return status
    }

    override suspend fun syncPair(code: String, deviceName: String): SyncStatus {
        record("syncPair:$code:$deviceName")
        status = status.copy(state = SyncState.IDLE, backend = SyncBackendView("paired-device", "Synthetic computer"))
        return status
    }

    override suspend fun syncUnlock(passphrase: String, remember: Boolean): SyncStatus {
        record("syncUnlock")
        status = status.copy(state = SyncState.IDLE)
        return status
    }

    override suspend fun syncRun(): SyncStatus {
        record("syncRun")
        return status
    }

    override suspend fun syncCancel() = record("syncCancel")

    override suspend fun syncSetOptions(options: SyncOptions): SyncStatus {
        record("syncSetOptions")
        status = status.copy(
            options = options,
            state = if (options.paused) SyncState.PAUSED else SyncState.IDLE,
        )
        return status
    }

    private fun setVault(match: (SyncVault) -> Boolean, state: VaultSyncState): SyncStatus {
        status = status.copy(vaults = status.vaults.map { if (match(it)) it.copy(state = state) else it })
        return status
    }

    override suspend fun syncEnrollVault(scopeId: String): SyncStatus {
        record("syncEnrollVault:$scopeId")
        return setVault({ it.scopeId == scopeId }, VaultSyncState.SYNCED)
    }

    override suspend fun syncDownloadVault(syncId: String, name: String): SyncStatus {
        record("syncDownloadVault:$syncId")
        return setVault({ it.syncId == syncId }, VaultSyncState.SYNCED)
    }

    override suspend fun syncStopVault(syncId: String): SyncStatus {
        record("syncStopVault:$syncId")
        return setVault({ it.syncId == syncId }, VaultSyncState.SKIPPED)
    }

    override suspend fun syncConfirmDeletions(syncId: String): SyncStatus {
        record("syncConfirmDeletions:$syncId")
        return setVault({ it.syncId == syncId }, VaultSyncState.SYNCED)
    }

    override suspend fun syncResolve(conflictId: String, choice: ConflictChoice): SyncStatus {
        record("syncResolve:$conflictId:${choice.wire}")
        status = status.copy(conflicts = status.conflicts.filterNot { it.id == conflictId })
        return status
    }

    override suspend fun syncDisconnect(): SyncStatus {
        record("syncDisconnect")
        status = SyncStatus()
        return status
    }
}
