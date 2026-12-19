package dev.mbianchi.denote.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mbianchi.denote.bridge.Entry
import dev.mbianchi.denote.bridge.SearchHit
import dev.mbianchi.denote.ui.BridgeProvider
import dev.mbianchi.denote.ui.launchReporting
import dev.mbianchi.denote.ui.reporting
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BrowserState(
    val loading: Boolean = true,
    val entries: List<Entry> = emptyList(),
    /** The open folder, relative to the vault; empty at the root. */
    val folder: String = "",
    val query: String = "",
    val hits: List<SearchHit> = emptyList(),
    val searching: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** A note to open, set once after it is created. */
    val created: String? = null,
) {
    /** The open folder's children: folders first, then files, by name. */
    val children: List<Entry>
        get() = entries.filter { it.parent == folder }
            .sortedWith(compareByDescending<Entry> { it.isFolder }.thenBy { it.name.lowercase() })
}

class BrowserViewModel(
    private val bridge: BridgeProvider,
    private val vault: String,
    /** Called after a local change so sync runs when a connection is available. */
    private val onChanged: () -> Unit,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()
    private var search: Job? = null
    private var appliedSeen = -1L

    fun refresh() = launch("Loading the vault") { reload() }

    private suspend fun reload() {
        val entries = bridge().entries(vault)
        _state.update { state ->
            val folder = state.folder.takeIf { open ->
                open.isEmpty() || entries.any { it.isFolder && it.path == open }
            }.orEmpty()
            state.copy(loading = false, entries = entries, folder = folder)
        }
    }

    /** Reloads when sync changed files since the last check. */
    suspend fun reloadIfSyncApplied() = reporting("Checking for synced changes", {}) {
        val applied = bridge().events().applied
        if (appliedSeen != -1L && applied != appliedSeen) reload()
        appliedSeen = applied
    }

    fun openFolder(path: String) = _state.update { it.copy(folder = path) }

    /** Goes to the parent folder. Returns false at the vault root. */
    fun up(): Boolean {
        val folder = _state.value.folder
        if (folder.isEmpty()) return false
        openFolder(folder.substringBeforeLast('/', ""))
        return true
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query, searching = query.isNotBlank()) }
        search?.cancel()
        if (query.isBlank()) {
            _state.update { it.copy(hits = emptyList()) }
            return
        }
        search = launch("Searching") {
            delay(SEARCH_DEBOUNCE_MS)
            val hits = bridge().search(vault, query)
            _state.update { it.copy(hits = hits, searching = false) }
        }
    }

    fun createNote(name: String) = launch("Creating the note") {
        val file = if (name.contains('.')) name.trim() else "${name.trim()}.md"
        val path = inFolder(file)
        bridge().createNote(vault, path, "")
        changed()
        _state.update { it.copy(created = path) }
    }

    fun createFolder(name: String) = launch("Creating the folder") {
        bridge().createFolder(vault, inFolder(name.trim()))
        changed()
    }

    fun rename(entry: Entry, name: String) = launch("Renaming") {
        val target = listOf(entry.parent, name.trim()).filter { it.isNotEmpty() }.joinToString("/")
        bridge().rename(vault, entry.path, target)
        changed()
    }

    fun trash(entry: Entry) = launch("Moving to trash") {
        bridge().trash(vault, entry.path)
        changed()
        _state.update { it.copy(notice = "${entry.name} moved to trash") }
    }

    /** Appends a line to today's daily note. */
    fun capture(text: String) = launch("Capturing") {
        val note = bridge().appendDaily(vault, today().toString(), text)
        changed()
        _state.update { it.copy(notice = "Added to ${note.path}") }
    }

    fun consumeCreated() = _state.update { it.copy(created = null) }

    fun dismissMessages() = _state.update { it.copy(error = null, notice = null) }

    private fun inFolder(name: String): String =
        listOf(_state.value.folder, name).filter { it.isNotEmpty() }.joinToString("/")

    private suspend fun changed() {
        reload()
        onChanged()
    }

    private fun launch(action: String, block: suspend () -> Unit) = launchReporting(
        action,
        { message -> _state.update { it.copy(loading = false, searching = false, error = message) } },
        block,
    )

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}
