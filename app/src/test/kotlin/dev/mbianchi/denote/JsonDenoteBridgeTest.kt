package dev.mbianchi.denote

import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.bridge.JsonDenoteBridge
import dev.mbianchi.denote.bridge.SetupMode
import dev.mbianchi.denote.bridge.SyncBackendRequest
import dev.mbianchi.denote.bridge.SyncSetupRequest
import dev.mbianchi.denote.bridge.SyncState
import dev.mbianchi.denote.bridge.VaultSyncState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonDenoteBridgeTest {
    private val sent = mutableListOf<Pair<String, String>>()

    private fun TestScope.bridge(reply: String) = JsonDenoteBridge(
        transport = { method, args ->
            sent += method to args
            reply
        },
        dispatcher = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun decodesAnOkEnvelope() = runTest {
        val note = bridge("""{"ok":{"path":"Ideas.md","content":"synthetic","revision":"abc","extra":1}}""")
            .read("/vaults/Demo", "Ideas.md")

        assertEquals("synthetic", note.content)
        assertEquals("abc", note.revision)
        val (method, args) = sent.single()
        assertEquals("files.read", method)
        assertEquals("Ideas.md", Json.parseToJsonElement(args).jsonObject["path"]?.jsonPrimitive?.content)
    }

    @Test
    fun turnsAnErrorEnvelopeIntoABridgeException() = runTest {
        val bridge = bridge("""{"error":{"kind":"conflict","message":"The note changed on disk"}}""")

        val error = runCatching { bridge.write("/vaults/Demo", "Ideas.md", "text", "abc") }.exceptionOrNull()

        assertTrue(error is BridgeException)
        error as BridgeException
        assertTrue(error.isConflict)
        assertEquals("The note changed on disk", error.message)
    }

    @Test
    fun rejectsAnEnvelopeWithNoResult() = runTest {
        val bridge = bridge("{}")
        val error = runCatching { bridge.vaults() }.exceptionOrNull()
        assertTrue(error is BridgeException)
        assertFalse((error as BridgeException).isConflict)
    }

    @Test
    fun decodesSyncStatusStates() = runTest {
        val status = bridge(
            """{"ok":{"state":"needs-passphrase","vaults":[
                {"syncId":"v1","name":"Demo","state":"pending-mapping"},
                {"name":"Local","scopeId":"s1","state":"not-enrolled"}]}}""",
        ).syncStatus()

        assertEquals(SyncState.NEEDS_PASSPHRASE, status.state)
        assertEquals(
            listOf(VaultSyncState.PENDING_MAPPING, VaultSyncState.NOT_ENROLLED),
            status.vaults.map { it.state },
        )
    }

    @Test
    fun encodesTheSetupRequestTheWayTheCoreExpects() = runTest {
        bridge("""{"ok":{"state":"idle"}}""").syncConfigure(
            SyncSetupRequest(
                mode = SetupMode.JOIN,
                deviceName = "Test phone",
                passphrase = "synthetic passphrase",
                rememberPassphrase = true,
                backend = SyncBackendRequest.WebDav("https://dav.example.test/denote", "tester", "not-a-real-password"),
            ),
        )

        val (method, args) = sent.single()
        assertEquals("sync.configure", method)
        val request = Json.parseToJsonElement(args).jsonObject
        assertEquals("join", request["mode"]?.jsonPrimitive?.content)
        val backend = request.getValue("backend").jsonObject
        assertEquals("webdav", backend["kind"]?.jsonPrimitive?.content)
        assertEquals("https://dav.example.test/denote", backend["url"]?.jsonPrimitive?.content)
    }

    @Test
    fun failsLoudlyOnMalformedJson() {
        assertThrows(Exception::class.java) {
            runBlocking {
                JsonDenoteBridge({ _, _ -> "not json" }).vaults()
            }
        }
    }
}
