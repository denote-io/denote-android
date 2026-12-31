package dev.mbianchi.denote

import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.bridge.ConflictChoice
import dev.mbianchi.denote.bridge.SetupMode
import dev.mbianchi.denote.bridge.SyncBackendRequest
import dev.mbianchi.denote.bridge.SyncConflict
import dev.mbianchi.denote.bridge.SyncSetupRequest
import dev.mbianchi.denote.bridge.SyncState
import dev.mbianchi.denote.bridge.SyncStatus
import dev.mbianchi.denote.bridge.SyncVault
import dev.mbianchi.denote.bridge.VaultSyncState
import dev.mbianchi.denote.data.MacAddress
import dev.mbianchi.denote.data.MacMemory
import dev.mbianchi.denote.ui.sync.SyncViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val bridge = FakeBridge()
    private var scheduled = 0
    private var cancelled = 0

    private val macMemory = object : MacMemory {
        override var address = ""
        override var tailscaleIps: List<String>? = null
    }

    private fun sync() = SyncViewModel({ bridge }, onConfigured = { scheduled++ }, onDisconnected = { cancelled++ }, macAddress = MacAddress(macMemory) { null })

    private val request = SyncSetupRequest(
        mode = SetupMode.JOIN,
        deviceName = "Test phone",
        passphrase = "synthetic passphrase",
        rememberPassphrase = true,
        backend = SyncBackendRequest.WebDav("https://dav.example.test/denote", "tester", "not-a-real-password"),
    )

    @Test
    fun configuringSchedulesBackgroundSync() = runTest(main.dispatcher) {
        val sync = sync()
        sync.configure(request)
        advanceUntilIdle()

        assertEquals(SyncState.IDLE, sync.state.value.status?.state)
        assertEquals(1, scheduled)
        assertFalse(sync.state.value.busy)
    }

    @Test
    fun pairingSchedulesBackgroundSync() = runTest(main.dispatcher) {
        val sync = sync()
        sync.pair(" denote-pair:1?synthetic\n", "Test phone ")
        advanceUntilIdle()

        assertEquals(listOf("syncPair:denote-pair:1?synthetic:Test phone"), bridge.calls)
        assertTrue(sync.state.value.status?.backend?.isPairedComputer == true)
        assertEquals(1, scheduled)
    }

    @Test
    fun aRefusedCodeShowsTheErrorAndSchedulesNothing() = runTest(main.dispatcher) {
        val sync = sync()
        bridge.failNext = BridgeException("state", "This QR code was already used or has expired.")
        sync.pair("denote-pair:1?synthetic", "Test phone")
        advanceUntilIdle()

        assertEquals("This QR code was already used or has expired.", sync.state.value.error)
        assertEquals(0, scheduled)
    }

    @Test
    fun aFailedSetupShowsTheErrorAndSchedulesNothing() = runTest(main.dispatcher) {
        val sync = sync()
        bridge.failNext = BridgeException("auth", "The passphrase does not match this sync store")
        sync.configure(request)
        advanceUntilIdle()

        assertEquals("The passphrase does not match this sync store", sync.state.value.error)
        assertEquals(SyncState.NOT_CONFIGURED, sync.state.value.status?.state)
        assertEquals(0, scheduled)
        assertFalse(sync.state.value.busy)
    }

    @Test
    fun downloadingAVaultAlsoRunsACycle() = runTest(main.dispatcher) {
        val remote = SyncVault(syncId = "v1", name = "Demo", state = VaultSyncState.PENDING_MAPPING)
        bridge.status = SyncStatus(state = SyncState.IDLE, vaults = listOf(remote))
        val sync = sync()

        sync.download(remote)
        advanceUntilIdle()

        assertEquals(listOf("syncDownloadVault:v1", "syncRun"), bridge.calls)
        assertEquals(VaultSyncState.SYNCED, sync.state.value.status?.vaults?.single()?.state)
    }

    @Test
    fun enrollingALocalVaultUsesItsScope() = runTest(main.dispatcher) {
        val local = SyncVault(name = "Local", scopeId = "s1", state = VaultSyncState.NOT_ENROLLED)
        bridge.status = SyncStatus(state = SyncState.IDLE, vaults = listOf(local))
        val sync = sync()

        sync.enroll(local)
        advanceUntilIdle()

        assertEquals(listOf("syncEnrollVault:s1"), bridge.calls)
    }

    @Test
    fun pausingKeepsTheOtherOptions() = runTest(main.dispatcher) {
        bridge.status = SyncStatus(state = SyncState.IDLE)
        val sync = sync()
        sync.refresh()

        sync.setPaused(true)
        advanceUntilIdle()

        assertTrue(bridge.status.options.paused)
        assertEquals(15, bridge.status.options.intervalMinutes)
        assertEquals(SyncState.PAUSED, sync.state.value.status?.state)
    }

    @Test
    fun resolvingAConflictSendsTheChoice() = runTest(main.dispatcher) {
        val conflict = SyncConflict("c1", "file", "Ideas.md", "edited here", "edited there", "Laptop", "2026-01-15T10:00:00Z")
        bridge.status = SyncStatus(state = SyncState.IDLE, conflicts = listOf(conflict))
        val sync = sync()

        sync.resolve("c1", ConflictChoice.REMOTE)
        advanceUntilIdle()

        assertEquals(listOf("syncResolve:c1:remote"), bridge.calls)
        assertTrue(sync.state.value.status?.conflicts?.isEmpty() == true)
    }

    @Test
    fun disconnectingStopsBackgroundSync() = runTest(main.dispatcher) {
        bridge.status = SyncStatus(state = SyncState.IDLE)
        val sync = sync()

        sync.disconnect()
        advanceUntilIdle()

        assertEquals(SyncState.NOT_CONFIGURED, sync.state.value.status?.state)
        assertEquals(1, cancelled)
    }
}
