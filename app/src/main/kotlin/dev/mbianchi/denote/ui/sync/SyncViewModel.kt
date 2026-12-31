package dev.mbianchi.denote.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mbianchi.denote.bridge.ConflictChoice
import dev.mbianchi.denote.bridge.DenoteBridge
import dev.mbianchi.denote.bridge.SyncSetupRequest
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.SyncVault
import dev.mbianchi.denote.data.MacAddress
import dev.mbianchi.denote.ui.BridgeProvider
import dev.mbianchi.denote.ui.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncUiState(
    val status: SyncStatus? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

class SyncViewModel(
    private val bridge: BridgeProvider,
    /** Called when sync is set up, so background sync is scheduled. */
    private val onConfigured: () -> Unit,
    /** Called when sync is disconnected, so background sync stops. */
    private val onDisconnected: () -> Unit,
    val macAddress: MacAddress,
) : ViewModel() {
    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    /** Reads the current status without marking the screen busy. */
    suspend fun refresh() {
        try {
            val status = bridge().syncStatus()
            _state.update { it.copy(status = status) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.update { it.copy(error = error.userMessage("Reading the sync status")) }
        }
    }

    fun configure(request: SyncSetupRequest) = change("Setting up sync") {
        val status = it.syncConfigure(request)
        onConfigured()
        status
    }

    /** Joins with a pairing code, scanned or typed. */
    fun pair(code: String, deviceName: String) = change("Pairing") {
        val status = it.syncPair(code.trim(), deviceName.trim())
        macAddress.remember(code)
        onConfigured()
        status
    }

    fun unlock(passphrase: String, remember: Boolean) =
        change("Unlocking sync") { it.syncUnlock(passphrase, remember) }

    fun runNow() = change("Syncing") { it.syncRun() }

    /** Syncs again, and tells whether the paired computer answered. */
    suspend fun reconnect(): Boolean {
        runNow().join()
        return _state.value.status?.lastRun?.ok == true
    }

    fun cancel() = viewModelScope.launch {
        try {
            bridge().syncCancel()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.update { it.copy(error = error.userMessage("Cancelling sync")) }
        }
    }

    fun setPaused(paused: Boolean) = change("Updating sync") { core ->
        val options = _state.value.status?.options ?: return@change core.syncStatus()
        core.syncSetOptions(options.copy(paused = paused))
    }

    fun enroll(vault: SyncVault) = change("Sharing the vault") { core ->
        core.syncEnrollVault(requireNotNull(vault.scopeId) { "The vault has no local folder" })
    }

    fun download(vault: SyncVault) = change("Downloading the vault") { core ->
        core.syncDownloadVault(requireNotNull(vault.syncId) { "The vault is not in the store" }, vault.name)
        // The first cycle fetches the vault's files.
        core.syncRun()
    }

    fun stop(vault: SyncVault) = change("Stopping sync for the vault") { core ->
        core.syncStopVault(requireNotNull(vault.syncId) { "The vault is not in the store" })
    }

    fun confirmDeletions(vault: SyncVault) = change("Confirming deletions") { core ->
        core.syncConfirmDeletions(requireNotNull(vault.syncId) { "The vault is not in the store" })
    }

    fun resolve(conflictId: String, choice: ConflictChoice) =
        change("Resolving the conflict") { it.syncResolve(conflictId, choice) }

    fun disconnect() = change("Disconnecting sync") {
        val status = it.syncDisconnect()
        macAddress.forget()
        onDisconnected()
        status
    }

    fun showError(message: String) = _state.update { it.copy(error = message) }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun change(action: String, block: suspend (DenoteBridge) -> SyncStatus) =
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val status = block(bridge())
                _state.update { it.copy(status = status, busy = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(busy = false, error = error.userMessage(action)) }
                refresh()
            }
        }
}
