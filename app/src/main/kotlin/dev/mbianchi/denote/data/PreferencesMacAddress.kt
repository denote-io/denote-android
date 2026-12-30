package dev.mbianchi.denote.data

import android.content.Context
import androidx.core.content.edit

/** The paired Mac's Tailscale address. Sync does not know it: it connects to the computer's network address. */
class PreferencesMacAddress(context: Context) {
    private val preferences = context.getSharedPreferences("mac", Context.MODE_PRIVATE)

    var value: String
        get() = preferences.getString(ADDRESS, "").orEmpty()
        set(value) = preferences.edit { putString(ADDRESS, value) }

    private companion object {
        const val ADDRESS = "address"
    }
}
