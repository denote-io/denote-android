package dev.mbianchi.denote

import dev.mbianchi.denote.data.MacOpener
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MacOpenerTest {
    private val asked = mutableListOf<String>()

    private fun opener(vararg answers: Pair<Int, String>): MacOpener {
        val left = ArrayDeque(answers.toList())
        return MacOpener { method, path ->
            asked += "$method $path"
            left.removeFirst().let { (status, body) -> MacOpener.Answer(status, body) }
        }
    }

    private fun status(state: String, error: String? = null) =
        """{"id":"denote","name":"Denote","state":"$state"${error?.let { ""","error":"$it"""" }.orEmpty()}}"""

    private val helper = 200 to """{"app":"open-on-mac","apiVersion":1}"""

    @Test
    fun `looks for the helper next to a Tailscale address only`() {
        assertEquals("https://mac.example.ts.net:8445", MacOpener.helperFor("https://Mac.example.ts.net:10000/app"))
        for (other in listOf("http://mac.example.ts.net", "https://192.168.1.2:8443", "https://ts.net.example.com", "https://mac.example.com", "not an address")) {
            assertNull(other, MacOpener.helperFor(other))
        }
    }

    @Test
    fun `is available when the helper may open the app`() = runBlocking {
        assertTrue(opener(helper, 200 to status("stopped")).available())
        assertEquals(listOf("GET identity", "GET apps/denote"), asked)
    }

    @Test
    fun `is not available without the helper, or when it refuses`() = runBlocking {
        assertFalse(opener(502 to "").available())
        assertFalse(opener(200 to "<!doctype html>").available())
        assertFalse(opener(200 to """{"app":"another-app"}""").available())
        assertFalse(opener(helper, 403 to """{"error":{"code":"identity_not_allowed","message":"No"}}""").available())
        assertFalse(MacOpener { _, _ -> throw IOException("no answer") }.available())
    }

    @Test
    fun `waits until the app runs`() = runBlocking {
        opener(202 to status("starting"), 200 to status("starting"), 200 to status("running")).open()
        assertEquals(listOf("POST apps/denote/open", "GET apps/denote", "GET apps/denote"), asked)
    }

    @Test
    fun `says why the app did not open`() {
        fun failure(vararg answers: Pair<Int, String>) = assertThrows(IOException::class.java) { runBlocking { opener(*answers).open() } }.message
        assertEquals("It is not installed", failure(202 to status("starting"), 200 to status("stopped", "It is not installed")))
        assertEquals("Not allowed", failure(403 to """{"error":{"code":"identity_not_allowed","message":"Not allowed"}}"""))
        assertEquals("The Mac could not open Denote.", failure(502 to ""))
    }
}
