package dev.mbianchi.denote.data

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Opens Denote on the paired Mac through Open on Mac, a helper that keeps running there when Denote is closed.
 * It knows the phone by its Tailscale login, so it never gets a token of this app.
 */
class MacOpener(private val send: suspend (method: String, path: String) -> Answer) {
    constructor(helper: String) : this({ method, path -> request(helper, method, path) })

    data class Answer(val status: Int, val body: String)

    /** False when the computer has no helper, or its helper may not open Denote for this phone. */
    suspend fun available(): Boolean = try {
        val identity = send("GET", "identity")
        identity.status == 200 && identity.text("app") == "open-on-mac" && send("GET", APP).status == 200
    } catch (_: IOException) {
        false
    }

    /** Returns once Denote runs on the Mac. Throws an [IOException] that says why it did not open. */
    suspend fun open() {
        var answer = send("POST", "$APP/open")
        while (answer.status in 200..299 && answer.text("state") == "starting") {
            delay(POLL_MS)
            answer = send("GET", APP)
        }
        if (answer.status in 200..299 && answer.text("state") == "running") return
        throw IOException(answer.text("error") ?: "The Mac could not open Denote.")
    }

    companion object {
        private const val TAG = "OpenOnMac"
        private const val APP = "apps/denote"
        private const val PORT = 8445
        private const val POLL_MS = 1_500L
        private const val TIMEOUT_MS = 10_000
        private const val MAX_BODY = 16 * 1024

        /** Where the helper of the computer at [address] would be, or null when that is not a Tailscale address. */
        fun helperFor(address: String): String? {
            val uri = try {
                URI(address)
            } catch (_: URISyntaxException) {
                return null
            }
            val host = uri.host?.lowercase()?.takeIf { it.endsWith(".ts.net") } ?: return null
            return if (uri.scheme.equals("https", ignoreCase = true)) "https://$host:$PORT" else null
        }

        private suspend fun request(helper: String, method: String, path: String): Answer = withContext(Dispatchers.IO) {
            val connection = URL("$helper/api/v1/$path").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.instanceFollowRedirects = false
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("X-Open-On-Mac", "1")
                val status = connection.responseCode
                val stream = if (status < 400) connection.inputStream else connection.errorStream
                Answer(status, stream?.use { it.reader().readLimited() }.orEmpty())
            } catch (e: IOException) {
                Log.i(TAG, "The Mac's helper did not answer: ${e.javaClass.simpleName}")
                throw IOException("The Mac does not answer. It may be asleep, or Tailscale may be off.", e)
            } finally {
                connection.disconnect()
            }
        }

        private fun java.io.Reader.readLimited(): String {
            val buffer = CharArray(MAX_BODY)
            var length = 0
            while (length < MAX_BODY) {
                val read = read(buffer, length, MAX_BODY - length)
                if (read < 0) break
                length += read
            }
            return String(buffer, 0, length)
        }

        /** A text field of the answer, or the message of its error. */
        private fun Answer.text(key: String): String? {
            val answer = try {
                Json.parseToJsonElement(body).jsonObject
            } catch (_: SerializationException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            val value = answer[key]
            return ((value as? JsonObject)?.get("message") as? JsonPrimitive ?: value as? JsonPrimitive)?.contentOrNull
        }
    }
}
