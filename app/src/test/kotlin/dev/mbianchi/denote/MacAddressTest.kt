package dev.mbianchi.denote

import dev.mbianchi.denote.data.MacAddress
import dev.mbianchi.denote.data.MacMemory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAddressTest {
    private class Memory(override var address: String = "", override var tailscaleIps: List<String>? = null) : MacMemory

    private val memory = Memory()
    private val names = mutableMapOf("100.64.1.2" to "Mac.example.ts.net.")
    private val asked = mutableListOf<String>()
    private val mac = MacAddress(memory) { ip -> asked += ip; names[ip] }

    @Test
    fun theNameComesFromTheTailscaleAddressInTheCode() = runTest {
        mac.remember("denote-pair:1?h=192.168.1.5,100.64.1.2&p=47653&f=synthetic&s=synthetic")
        assertFalse(mac.askUser)
        assertEquals("https://mac.example.ts.net", mac.find())
        assertEquals("https://mac.example.ts.net", mac.find())
        assertEquals(listOf("100.64.1.2"), asked)
    }

    @Test
    fun itIsLookedUpAgainOnceTailscaleIsOn() = runTest {
        val name = names.remove("100.64.1.2")!!
        mac.remember("denote-pair:1?h=100.64.1.2&p=1&f=a&s=b")
        assertEquals("", mac.find())
        names["100.64.1.2"] = name
        assertEquals("https://mac.example.ts.net", mac.find())
    }

    @Test
    fun onlyTailscaleNamesAndAddressesCount() = runTest {
        names["100.64.1.2"] = "elsewhere.example.com"
        mac.remember("denote-pair:1?h=100.64.1.2,100.200.1.1,10.0.0.1,100.64.1&p=1&f=a&s=b")
        assertEquals(listOf("100.64.1.2"), memory.tailscaleIps)
        assertEquals("", mac.find())
        mac.remember("denote-pair:1?h=10.0.0.1&p=1&f=a&s=b")
        assertEquals("", mac.find())
        assertFalse(mac.askUser)
    }

    @Test
    fun anOlderPairingAsksTheUserAndANewOneForgetsTheAnswer() = runTest {
        assertTrue(mac.askUser)
        mac.enter("https://old.example.ts.net")
        assertEquals("https://old.example.ts.net", mac.find())
        mac.remember("denote-pair:1?h=100.64.1.2&p=1&f=a&s=b")
        assertEquals("https://mac.example.ts.net", mac.find())
        mac.forget()
        assertTrue(mac.askUser)
    }
}
