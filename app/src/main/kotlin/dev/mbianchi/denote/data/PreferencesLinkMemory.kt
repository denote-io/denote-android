package dev.mbianchi.denote.data

import android.content.Context
import androidx.core.content.edit
import dev.mbianchi.denote.ui.editor.LinkMemory

class PreferencesLinkMemory(context: Context) : LinkMemory {
    private val preferences = context.getSharedPreferences("links", Context.MODE_PRIVATE)

    override var askBeforeOpening: Boolean
        get() = preferences.getBoolean(ASK, true)
        set(value) = preferences.edit { putBoolean(ASK, value) }

    private companion object {
        const val ASK = "ask-before-opening"
    }
}
