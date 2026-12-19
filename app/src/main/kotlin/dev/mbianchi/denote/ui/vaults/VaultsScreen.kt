package dev.mbianchi.denote.ui.vaults

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mbianchi.denote.R
import dev.mbianchi.denote.bridge.SyncState
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.VaultInfo
import dev.mbianchi.denote.ui.EmptyState
import dev.mbianchi.denote.ui.LoadingBox
import dev.mbianchi.denote.ui.MessageEffect
import dev.mbianchi.denote.ui.TextPromptDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultsScreen(
    viewModel: VaultsViewModel,
    updateCard: @Composable () -> Unit,
    updateError: String?,
    onUpdateErrorShown: () -> Unit,
    onOpenVault: (VaultInfo) -> Unit,
    onOpenSync: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var creating by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    MessageEffect(state.error, snackbar, viewModel::dismissError)
    MessageEffect(updateError, snackbar, onUpdateErrorShown)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vaults") },
                actions = {
                    IconButton(onClick = onOpenSync) {
                        Icon(painterResource(R.drawable.ic_sync), contentDescription = "Sync")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                // Screen readers only read the icon of this button, not its text.
                icon = { Icon(Icons.Default.Add, contentDescription = "New vault") },
                text = { Text("New vault") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            updateCard()
            when {
                state.loading -> LoadingBox()
                state.vaults.isEmpty() -> EmptyState(
                    title = "No vaults on this phone",
                    hint = "Create a vault, or open Sync to download the ones on your other devices.",
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    item { SyncSummary(state.sync, onOpenSync) }
                    items(state.vaults, key = { it.path }) { vault ->
                        ListItem(
                            supportingContent = if (vault.encrypted) {
                                { Text("Encrypted. Not readable on Android yet.") }
                            } else {
                                null
                            },
                            leadingContent = {
                                if (vault.encrypted) {
                                    Icon(Icons.Default.Lock, contentDescription = null)
                                } else {
                                    Icon(painterResource(R.drawable.ic_folder), contentDescription = null)
                                }
                            },
                            modifier = Modifier.clickable(enabled = !vault.encrypted) { onOpenVault(vault) },
                        ) { Text(vault.name) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (creating) {
        TextPromptDialog(
            title = "New vault",
            label = "Name",
            confirm = "Create",
            onConfirm = {
                creating = false
                viewModel.createVault(it)
            },
            onDismiss = { creating = false },
        )
    }
}

@Composable
private fun SyncSummary(sync: SyncStatus?, onOpenSync: () -> Unit) {
    val summary = when (sync?.state) {
        null, SyncState.NOT_CONFIGURED -> "Sync is off. Tap to set it up."
        SyncState.NEEDS_PASSPHRASE -> "Sync needs your passphrase."
        SyncState.RUNNING -> "Syncing…"
        SyncState.PAUSED -> "Sync is paused."
        SyncState.ERROR -> sync.lastRun?.message ?: "Sync failed."
        SyncState.IDLE -> sync.lastRun?.message ?: "Sync is on."
    }
    ListItem(
        supportingContent = { Text(summary) },
        leadingContent = { Icon(painterResource(R.drawable.ic_sync), contentDescription = null) },
        modifier = Modifier.clickable(onClick = onOpenSync),
    ) { Text("Sync") }
    HorizontalDivider()
}
