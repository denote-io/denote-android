package dev.mbianchi.denote.ui.vaults

import androidx.lifecycle.ViewModel
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.VaultInfo
import dev.mbianchi.denote.ui.BridgeProvider
import dev.mbianchi.denote.ui.launchReporting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class VaultsState(
    val loading: Boolean = true,
    val vaults: List<VaultInfo> = emptyList(),
    val sync: SyncStatus? = null,
    val error: String? = null,
)

class VaultsViewModel(private val bridge: BridgeProvider) : ViewModel() {
    private val _state = MutableStateFlow(VaultsState())
    val state: StateFlow<VaultsState> = _state.asStateFlow()

    fun refresh() = launch("Loading vaults") {
        val core = bridge()
        val vaults = core.vaults()
        val sync = core.syncStatus()
        _state.update { it.copy(loading = false, vaults = vaults, sync = sync) }
    }

    fun createVault(name: String) = launch("Creating the vault") {
        bridge().createVault(name)
        refresh()
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun launch(action: String, block: suspend () -> Unit) =
        launchReporting(action, { message -> _state.update { it.copy(loading = false, error = message) } }, block)
}
