package dev.mbianchi.denote.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mbianchi.denote.data.MacOpener
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Opening Denote on the Mac from a screen that cannot reach it. */
@Stable
class OpenOnMac(private val opener: MacOpener, private val scope: CoroutineScope, private val reconnect: suspend () -> Boolean) {
    var available by mutableStateOf(false)
        private set
    var opening by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun look() {
        if (!available) available = opener.available()
    }

    fun open() {
        if (opening) return
        opening = true
        problem = null
        scope.launch {
            try {
                opener.open()
                repeat(RECONNECTS) {
                    if (reconnect()) return@launch
                    delay(RECONNECT_MS)
                }
                problem = "Denote is open on the Mac, but this phone cannot reach it yet."
            } catch (e: IOException) {
                problem = e.message
            } finally {
                opening = false
            }
        }
    }

    private companion object {
        const val RECONNECTS = 10
        const val RECONNECT_MS = 2_000L
    }
}

/**
 * Looks for the helper of the computer at [address] while [offline]. Null without a Tailscale address.
 * [reconnect] tries the computer again and tells whether it answered.
 */
@Composable
fun rememberOpenOnMac(address: String, offline: Boolean, reconnect: suspend () -> Boolean): OpenOnMac? {
    val helper = remember(address) { MacOpener.helperFor(address) } ?: return null
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(reconnect)
    val mac = remember(helper) { OpenOnMac(MacOpener(helper), scope) { latest() } }
    LaunchedEffect(mac, offline) { if (offline) mac.look() }
    return mac
}

/** Shows nothing on a computer without the helper. */
@Composable
fun OpenOnMacButton(mac: OpenOnMac?, modifier: Modifier = Modifier) {
    if (mac == null || !mac.available) return
    Column(modifier) {
        OutlinedButton(onClick = mac::open, enabled = !mac.opening, modifier = Modifier.fillMaxWidth()) {
            Text(if (mac.opening) "Opening on Mac…" else "Open on Mac")
        }
        mac.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}
