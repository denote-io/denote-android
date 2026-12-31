package dev.mbianchi.denote.ui.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mbianchi.denote.bridge.ConflictChoice
import dev.mbianchi.denote.bridge.SetupMode
import dev.mbianchi.denote.bridge.SyncBackendRequest
import dev.mbianchi.denote.bridge.SyncConflict
import dev.mbianchi.denote.bridge.SyncSetupRequest
import dev.mbianchi.denote.bridge.SyncState
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.SyncVault
import dev.mbianchi.denote.bridge.VaultSyncState
import dev.mbianchi.denote.data.MacOpener
import dev.mbianchi.denote.ui.AskForNotifications
import dev.mbianchi.denote.ui.ConfirmDialog
import dev.mbianchi.denote.ui.LoadingBox
import dev.mbianchi.denote.ui.MessageEffect
import kotlinx.coroutines.delay

private const val STATUS_POLL_MS = 1_500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(viewModel: SyncViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refresh()
                delay(STATUS_POLL_MS)
            }
        }
    }
    MessageEffect(state.error, snackbar, viewModel::dismissError)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sync") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val status = state.status
        if (status == null) {
            LoadingBox(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.state != SyncState.NOT_CONFIGURED) AskForNotifications()
            when (status.state) {
                SyncState.NOT_CONFIGURED -> Setup(enabled = !state.busy, viewModel)
                SyncState.NEEDS_PASSPHRASE -> if (status.backend?.isPairedComputer == true) {
                    Text("The sync key is missing on this phone. Disconnect sync, then scan a new QR code.")
                    DisconnectButton(enabled = !state.busy, onDisconnect = viewModel::disconnect)
                } else {
                    UnlockForm(enabled = !state.busy, onUnlock = viewModel::unlock)
                }
                else -> Connected(status, state.busy, viewModel)
            }
        }
    }
}

@Composable
private fun Setup(enabled: Boolean, viewModel: SyncViewModel) {
    var storage by rememberSaveable { mutableStateOf(false) }
    Text(
        "Sync keeps your vaults the same on this phone and your other devices, end-to-end " +
            "encrypted. Edits made offline sync later.",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (storage) {
        OutlinedButton(onClick = { storage = false }) { Text("Use a QR code instead") }
        StorageForm(enabled, onSubmit = viewModel::configure)
    } else {
        PairForm(enabled, onPair = viewModel::pair, onProblem = viewModel::showError)
        TextButton(onClick = { storage = true }) { Text("Set up WebDAV or S3 storage instead") }
    }
}

@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.CINNAMON_BUN)
private val asksForLocalNetwork = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN

private fun mayUseLocalNetwork(context: Context) = !asksForLocalNetwork ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
    PackageManager.PERMISSION_GRANTED

private const val LOCAL_NETWORK_NEEDED =
    "Denote needs the local network permission to reach your computer. Allow it in Android settings."

@Composable
private fun PairForm(enabled: Boolean, onPair: (String, String) -> Unit, onProblem: (String) -> Unit) {
    val context = LocalContext.current
    val deviceName = rememberTextFieldState(Build.MODEL.orEmpty())
    val code = rememberTextFieldState()
    var typing by rememberSaveable { mutableStateOf(false) }
    var scanning by rememberSaveable { mutableStateOf(false) }

    val askToScan = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        when {
            granted[Manifest.permission.CAMERA] != true -> {
                typing = true
                onProblem("Denote cannot use the camera. Allow it in Android settings, or enter the code instead.")
            }
            !mayUseLocalNetwork(context) -> onProblem(LOCAL_NETWORK_NEEDED)
            else -> scanning = true
        }
    }
    val askToPair = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onPair(code.text.toString(), deviceName.text.toString()) else onProblem(LOCAL_NETWORK_NEEDED)
    }

    Text("On your computer, open the Sync panel in Denote and choose Show QR code.")
    Field("Device name", deviceName)
    val ready = enabled && deviceName.text.isNotBlank()
    Button(
        enabled = ready,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            askToScan.launch(
                buildList {
                    add(Manifest.permission.CAMERA)
                    if (asksForLocalNetwork) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
                }.toTypedArray(),
            )
        },
    ) { Text("Scan QR code") }
    if (typing) {
        Field("Pairing code", code)
        OutlinedButton(
            enabled = ready && isPairingCode(code.text.toString()),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (asksForLocalNetwork && !mayUseLocalNetwork(context)) {
                    askToPair.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                } else {
                    onPair(code.text.toString(), deviceName.text.toString())
                }
            },
        ) { Text("Pair") }
    } else {
        TextButton(onClick = { typing = true }) { Text("Enter the code instead") }
    }
    if (scanning) {
        ScanDialog(
            onCode = {
                scanning = false
                onPair(it, deviceName.text.toString())
            },
            onClose = { scanning = false },
        )
    }
}

/** Without this permission a paired computer looks unreachable. The user may withdraw it at any time. */
@Composable
private fun LocalNetworkCard() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(mayUseLocalNetwork(context)) }
    LifecycleResumeEffect(context) {
        allowed = mayUseLocalNetwork(context)
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    if (allowed || !asksForLocalNetwork) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(LOCAL_NETWORK_NEEDED, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }) { Text("Allow") }
        }
    }
}

@Composable
private fun StorageForm(enabled: Boolean, onSubmit: (SyncSetupRequest) -> Unit) {
    var join by rememberSaveable { mutableStateOf(true) }
    var webdav by rememberSaveable { mutableStateOf(true) }
    val deviceName = rememberTextFieldState(Build.MODEL.orEmpty())
    val passphrase = rememberTextFieldState()
    val url = rememberTextFieldState()
    val username = rememberTextFieldState()
    val password = rememberTextFieldState()
    val endpoint = rememberTextFieldState()
    val region = rememberTextFieldState()
    val bucket = rememberTextFieldState()
    val prefix = rememberTextFieldState()
    var pathStyle by rememberSaveable { mutableStateOf(true) }
    val accessKeyId = rememberTextFieldState()
    val secretAccessKey = rememberTextFieldState()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = join, onClick = { join = true }, label = { Text("Join existing") })
        FilterChip(selected = !join, onClick = { join = false }, label = { Text("Start new") })
    }
    Text(
        if (join) {
            "Use the storage and passphrase you set up in Denote on your computer."
        } else {
            "Creates a new sync store. Other devices join it with the same passphrase."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Field("Device name", deviceName)
    Field("Sync passphrase", passphrase, secret = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = webdav, onClick = { webdav = true }, label = { Text("WebDAV") })
        FilterChip(selected = !webdav, onClick = { webdav = false }, label = { Text("S3-compatible") })
    }
    if (webdav) {
        Field("WebDAV URL", url, keyboard = KeyboardType.Uri)
        Field("Username", username)
        Field("Password", password, secret = true)
    } else {
        Field("Endpoint URL", endpoint, keyboard = KeyboardType.Uri)
        Field("Region", region)
        Field("Bucket", bucket)
        Field("Prefix (optional)", prefix)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = pathStyle, onCheckedChange = { pathStyle = it })
            Text("Path-style addressing", Modifier.padding(start = 12.dp))
        }
        Field("Access key ID", accessKeyId)
        Field("Secret access key", secretAccessKey, secret = true)
    }
    val complete = deviceName.text.isNotBlank() && passphrase.text.isNotEmpty() &&
        if (webdav) {
            url.text.isNotBlank() && username.text.isNotBlank() && password.text.isNotEmpty()
        } else {
            endpoint.text.isNotBlank() && bucket.text.isNotBlank() &&
                accessKeyId.text.isNotBlank() && secretAccessKey.text.isNotEmpty()
        }
    Button(
        enabled = enabled && complete,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            onSubmit(
                SyncSetupRequest(
                    mode = if (join) SetupMode.JOIN else SetupMode.CREATE,
                    deviceName = deviceName.text.trim().toString(),
                    passphrase = passphrase.text.toString(),
                    // Background sync needs the key without asking for the passphrase.
                    rememberPassphrase = true,
                    backend = if (webdav) {
                        SyncBackendRequest.WebDav(url.text.trim().toString(), username.text.trim().toString(), password.text.toString())
                    } else {
                        SyncBackendRequest.S3(
                            endpoint = endpoint.text.trim().toString(),
                            region = region.text.trim().toString(),
                            bucket = bucket.text.trim().toString(),
                            prefix = prefix.text.trim().toString(),
                            pathStyle = pathStyle,
                            accessKeyId = accessKeyId.text.trim().toString(),
                            secretAccessKey = secretAccessKey.text.toString(),
                        )
                    },
                ),
            )
        },
    ) { Text(if (join) "Join sync" else "Start sync") }
}

@Composable
private fun UnlockForm(enabled: Boolean, onUnlock: (String, Boolean) -> Unit) {
    val passphrase = rememberTextFieldState()
    Text("Enter the sync passphrase to unlock sync on this phone.")
    Field("Sync passphrase", passphrase, secret = true)
    Button(
        enabled = enabled && passphrase.text.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
        onClick = { onUnlock(passphrase.text.toString(), true) },
    ) { Text("Unlock") }
}

@Composable
private fun Connected(status: SyncStatus, busy: Boolean, viewModel: SyncViewModel) {
    val running = status.state == SyncState.RUNNING

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = when (status.state) {
                    SyncState.RUNNING -> status.progress?.let {
                        "Syncing: ${it.phase} ${it.done}/${it.total}"
                    } ?: "Syncing…"
                    SyncState.PAUSED -> "Paused"
                    SyncState.ERROR -> "Sync failed"
                    else -> "Up to date"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            status.backend?.let {
                Text(
                    if (it.isPairedComputer) "Paired with ${it.label}" else it.label,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            status.lastRun?.let {
                Text(
                    "${it.message} · ${it.finishedAt}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (it.ok) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            status.warnings.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (running) {
                    OutlinedButton(onClick = { viewModel.cancel() }) { Text("Cancel") }
                } else {
                    Button(enabled = !busy, onClick = { viewModel.runNow() }) { Text("Sync now") }
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { viewModel.setPaused(!status.options.paused) },
                ) { Text(if (status.options.paused) "Resume" else "Pause") }
            }
        }
    }

    if (status.backend?.isPairedComputer == true) {
        LocalNetworkCard()
        if (!running && status.lastRun?.ok == false) OpenOnMacCard(viewModel)
    }

    if (status.conflicts.isNotEmpty()) {
        Text("Conflicts", style = MaterialTheme.typography.titleSmall)
        status.conflicts.forEach { conflict -> ConflictCard(conflict, busy, viewModel::resolve) }
    }

    Text("Vaults", style = MaterialTheme.typography.titleSmall)
    if (status.vaults.isEmpty()) {
        Text(
            "No vaults yet. Vaults shared by your other devices appear here after the next sync.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    status.vaults.forEach { vault -> VaultCard(vault, busy, viewModel) }

    if (status.devices.isNotEmpty()) {
        Text("Devices", style = MaterialTheme.typography.titleSmall)
        status.devices.filterNot { it.retired }.forEach { device ->
            Text(
                if (device.isSelf) "${device.name} (this phone)" else device.name,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    DisconnectButton(enabled = !busy, onDisconnect = viewModel::disconnect)
}

/** Opens Denote on the paired Mac. Shows nothing when that Mac has no helper. */
@Composable
private fun OpenOnMacCard(viewModel: SyncViewModel) {
    val macAddress = viewModel.macAddress
    var address by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(macAddress) { address = macAddress.find() }
    val mac = rememberOpenOnMac(address, offline = true, viewModel::reconnect)
    val found = mac?.available == true
    if (!found && !macAddress.askUser) return

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Is Denote closed on your Mac?", style = MaterialTheme.typography.titleSmall)
            OpenOnMacButton(mac)
            if (macAddress.askUser) {
                if (!found) {
                    Text(
                        if (mac == null) {
                            "With the Open on Mac helper on your Mac, this phone can open it."
                        } else {
                            "No Open on Mac helper answers at $address."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                TextButton(onClick = { editing = true }) { Text(if (mac == null) "Enter the Mac's address" else "Change address") }
            }
        }
    }
    if (editing) {
        MacAddressDialog(address, onDismiss = { editing = false }) {
            macAddress.enter(it)
            address = it
            editing = false
        }
    }
}

@Composable
private fun MacAddressDialog(address: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val field = rememberTextFieldState(address.removePrefix("https://"))
    val entered = field.text.trim().toString().removePrefix("https://").trimEnd('/')
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mac's Tailscale address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Its name in the Tailscale app, such as my-mac.example.ts.net.")
                Field("Address", field, keyboard = KeyboardType.Uri)
            }
        },
        confirmButton = {
            TextButton(enabled = MacOpener.helperFor("https://$entered") != null, onClick = { onSave("https://$entered") }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DisconnectButton(enabled: Boolean, onDisconnect: () -> Unit) {
    var disconnecting by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { disconnecting = true }) {
        Text("Disconnect sync", color = MaterialTheme.colorScheme.error)
    }
    if (disconnecting) {
        ConfirmDialog(
            title = "Disconnect sync?",
            text = "Vaults stay on this phone. They stop syncing until you set sync up again.",
            confirm = "Disconnect",
            onConfirm = {
                disconnecting = false
                onDisconnect()
            },
            onDismiss = { disconnecting = false },
        )
    }
}

@Composable
private fun VaultCard(vault: SyncVault, busy: Boolean, viewModel: SyncViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(vault.name, style = MaterialTheme.typography.titleSmall)
            Text(
                text = vault.message ?: when (vault.state) {
                    VaultSyncState.SYNCED -> "Syncing"
                    VaultSyncState.NOT_ENROLLED -> "Only on this phone"
                    VaultSyncState.PENDING_MAPPING -> "On your other devices, not on this phone"
                    VaultSyncState.SKIPPED -> "Not synced to this phone"
                    VaultSyncState.PAUSED_CONFLICT -> "Paused until its conflict is resolved"
                    VaultSyncState.PAUSED_ENCRYPTION -> "Paused while its encryption changes"
                    VaultSyncState.PAUSED_DELETIONS -> "Paused: many files were deleted"
                    VaultSyncState.UNAVAILABLE -> "Not available"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (vault.state) {
                VaultSyncState.NOT_ENROLLED -> OutlinedButton(
                    enabled = !busy,
                    onClick = { viewModel.enroll(vault) },
                ) { Text("Sync this vault") }
                VaultSyncState.PENDING_MAPPING, VaultSyncState.SKIPPED -> OutlinedButton(
                    enabled = !busy,
                    onClick = { viewModel.download(vault) },
                ) { Text("Download to this phone") }
                VaultSyncState.PAUSED_DELETIONS -> OutlinedButton(
                    enabled = !busy,
                    onClick = { viewModel.confirmDeletions(vault) },
                ) { Text("Confirm deletions") }
                VaultSyncState.SYNCED -> TextButton(
                    enabled = !busy,
                    onClick = { viewModel.stop(vault) },
                ) { Text("Stop syncing") }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ConflictCard(
    conflict: SyncConflict,
    busy: Boolean,
    onResolve: (String, ConflictChoice) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(conflict.key ?: conflict.kind, style = MaterialTheme.typography.titleSmall)
            Text("This phone: ${conflict.localSummary}", style = MaterialTheme.typography.bodySmall)
            Text(
                "${conflict.remoteDevice}: ${conflict.remoteSummary}",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { onResolve(conflict.id, ConflictChoice.LOCAL) },
                ) { Text("Keep this phone's") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { onResolve(conflict.id, ConflictChoice.REMOTE) },
                ) { Text("Keep theirs") }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    state: TextFieldState,
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    if (secret) {
        OutlinedSecureTextField(
            state = state,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        OutlinedTextField(
            state = state,
            label = { Text(label) },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
