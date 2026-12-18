package dev.mbianchi.denote.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.bridge.DenoteBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Supplies the opened core; suspends until it is ready. */
typealias BridgeProvider = suspend () -> DenoteBridge

/** A message for the user, with the cause logged for debugging. */
fun Throwable.userMessage(action: String): String {
    Log.w("Denote", "$action failed", this)
    return when (this) {
        is BridgeException -> message
        else -> "$action failed: ${message ?: javaClass.simpleName}"
    }
}

/** Runs [block]; a failure is logged and handed to [onError] as a user message. */
suspend fun reporting(action: String, onError: (String) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        onError(error.userMessage(action))
    }
}

fun ViewModel.launchReporting(
    action: String,
    onError: (String) -> Unit,
    block: suspend () -> Unit,
): Job = viewModelScope.launch { reporting(action, onError, block) }
