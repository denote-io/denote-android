package dev.mbianchi.denote.data

import android.content.Context
import androidx.core.content.edit
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface MacMemory {
    /** `https://<name>.ts.net`, or empty while it is not known. */
    var address: String

    /** The Mac's Tailscale IP addresses from its pairing code. Null for a pairing made before the app kept them. */
    var tailscaleIps: List<String>?
}

class PreferencesMacMemory(context: Context) : MacMemory {
    private val preferences = context.getSharedPreferences("mac", Context.MODE_PRIVATE)

    override var address: String
        get() = preferences.getString(ADDRESS, "").orEmpty()
        set(value) = preferences.edit { putString(ADDRESS, value) }

    override var tailscaleIps: List<String>?
        get() = preferences.getString(IPS, null)?.split(',')?.filter(String::isNotEmpty)
        set(value) = preferences.edit { if (value == null) remove(IPS) else putString(IPS, value.joinToString(",")) }

    private companion object {
        const val ADDRESS = "address"
        const val IPS = "tailscale-ips"
    }
}

/**
 * Knows how to reach the helper on the paired Mac. The pairing code names IP addresses only, and the helper's
 * certificate needs the name, so the name comes from Tailscale's own DNS. A wrong answer fails the certificate check.
 */
class MacAddress(
    private val memory: MacMemory,
    private val nameOf: suspend (String) -> String? = ::reverseLookup,
) {
    /** Only a pairing that the app knows no addresses of needs the user's help. */
    val askUser: Boolean get() = memory.tailscaleIps == null

    fun remember(pairingCode: String) {
        memory.address = ""
        memory.tailscaleIps = tailscaleIpsIn(pairingCode)
    }

    fun enter(address: String) {
        memory.address = address
    }

    fun forget() {
        memory.address = ""
        memory.tailscaleIps = null
    }

    /** Empty when it is not known, or while Tailscale is off on this phone. */
    suspend fun find(): String {
        if (memory.address.isNotEmpty()) return memory.address
        for (ip in memory.tailscaleIps.orEmpty()) {
            val address = nameOf(ip)?.let { "https://${it.trimEnd('.').lowercase()}" } ?: continue
            if (MacOpener.helperFor(address) == null) continue
            memory.address = address
            return address
        }
        return ""
    }
}

/** The addresses in `h=` that belong to Tailscale's 100.64.0.0/10. */
internal fun tailscaleIpsIn(pairingCode: String): List<String> =
    pairingCode.trim().substringAfter('?', "").split('&')
        .firstOrNull { it.startsWith("h=") }?.removePrefix("h=")?.split(',').orEmpty()
        .filter { ip ->
            val parts = ip.split('.').map { it.toIntOrNull() ?: -1 }
            parts.size == 4 && parts.all { it in 0..255 } && parts[0] == 100 && parts[1] in 64..127
        }

private suspend fun reverseLookup(ip: String): String? = withContext(Dispatchers.IO) {
    val bytes = ip.split('.').map { it.toInt().toByte() }.toByteArray()
    InetAddress.getByAddress(bytes).canonicalHostName.takeIf { it != ip }
}
