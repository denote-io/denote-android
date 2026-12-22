package dev.mbianchi.denote.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.ui.BridgeProvider
import dev.mbianchi.denote.ui.launchReporting
import dev.mbianchi.denote.ui.reporting
import dev.mbianchi.denote.ui.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class EditorState(
    val loading: Boolean = true,
    val content: String = "",
    /** Bumped whenever [content] is replaced from disk, so the text field reloads it. */
    val loads: Int = 0,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    /** The file changed on disk (usually through sync) while it had unsaved edits. */
    val conflict: Boolean = false,
    /** Shows the rendered note. A note opens rendered unless it is empty, so a new note starts typing. */
    val preview: Boolean = false,
    /** A tapped link that leaves the app, waiting for the user to allow it. */
    val confirmLink: String? = null,
    /** A note a tapped link leads to; the screen opens it, then calls [EditorViewModel.consumeLink]. */
    val openNote: String? = null,
    /** An allowed link for another app; the screen opens it, then calls [EditorViewModel.consumeLink]. */
    val openExternal: String? = null,
    val error: String? = null,
)

class EditorViewModel(
    private val bridge: BridgeProvider,
    private val vault: String,
    private val path: String,
    /** Called after a save so sync runs when a connection is available. */
    private val onSaved: () -> Unit,
    private val links: LinkMemory,
    private val autosaveDelayMs: Long = 800,
) : ViewModel() {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()
    private val saving = Mutex()
    private var autosave: Job? = null
    private var revision: String? = null
    private var appliedSeen = -1L

    fun load() = launch("Opening the note") { reload() }

    private suspend fun reload() {
        val note = bridge().read(vault, path)
        revision = note.revision
        _state.update {
            it.copy(
                loading = false,
                content = note.content,
                loads = it.loads + 1,
                preview = if (it.loads == 0) note.content.isNotBlank() else it.preview,
                dirty = false,
                conflict = false,
            )
        }
    }

    /**
     * Takes the text field's [content]. [load] is the [EditorState.loads] the field was last filled
     * from: text from before the current load, such as the still empty field, is not an edit.
     */
    fun edit(content: String, load: Int) {
        val current = _state.value
        if (current.loads == 0 || load != current.loads || content == current.content) return
        _state.update { it.copy(content = content, dirty = true) }
        autosave?.cancel()
        if (_state.value.conflict) return
        autosave = viewModelScope.launch {
            delay(autosaveDelayMs)
            save()
        }
    }

    /** Saves pending edits now, for example when leaving the editor. */
    fun flush() {
        autosave?.cancel()
        if (_state.value.dirty && !_state.value.conflict) viewModelScope.launch { save() }
    }

    private suspend fun save(overwrite: Boolean = false) = saving.withLock {
        val content = _state.value.content
        _state.update { it.copy(saving = true) }
        try {
            val note = bridge().write(vault, path, content, revision.takeUnless { overwrite })
            revision = note.revision
            // Edits typed during the save stay dirty and are saved by the next autosave.
            _state.update {
                it.copy(saving = false, conflict = false, dirty = it.content != content)
            }
            onSaved()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: BridgeException) {
            _state.update {
                if (error.isConflict) {
                    it.copy(saving = false, conflict = true)
                } else {
                    it.copy(saving = false, error = error.userMessage("Saving"))
                }
            }
        } catch (error: Exception) {
            _state.update { it.copy(saving = false, error = error.userMessage("Saving")) }
        }
    }

    /** Resolves a conflict by keeping this device's text. */
    fun keepMine() {
        viewModelScope.launch { save(overwrite = true) }
    }

    /** Resolves a conflict by dropping this device's unsaved text. */
    fun takeTheirs() = launch("Reloading the note") { reload() }

    /** Picks up a synced version when there are no unsaved edits. */
    suspend fun reloadIfSyncApplied() = reporting("Checking for synced changes", {}) {
        val applied = bridge().events().applied
        val changed = appliedSeen != -1L && applied != appliedSeen
        appliedSeen = applied
        if (changed && !_state.value.dirty && !_state.value.saving) reload()
    }

    /** Follows a link tapped in the rendered note. */
    fun openLink(uri: String) = launch("Opening the link") {
        when (val target = resolveLink(uri, path, notes(uri))) {
            is LinkTarget.Note -> _state.update { it.copy(openNote = target.path) }
            is LinkTarget.Missing -> _state.update { it.copy(error = "No note named ${target.name} in this vault") }
            is LinkTarget.External -> _state.update {
                if (links.askBeforeOpening) it.copy(confirmLink = target.uri) else it.copy(openExternal = target.uri)
            }
            LinkTarget.Ignored -> Unit
        }
    }

    /** Lists the vault's notes only for links that can lead to one. */
    private suspend fun notes(uri: String): List<String> =
        if (isExternal(uri)) emptyList() else bridge().entries(vault).filter { it.isText }.map { it.path }

    fun confirmLink(dontAskAgain: Boolean) {
        if (dontAskAgain) links.askBeforeOpening = false
        _state.update { it.copy(confirmLink = null, openExternal = it.confirmLink) }
    }

    fun cancelLink() = _state.update { it.copy(confirmLink = null) }

    /** The system found no app for an allowed link. */
    fun cannotOpen(uri: String) = _state.update { it.copy(openExternal = null, error = "No app can open $uri") }

    fun consumeLink() = _state.update { it.copy(openNote = null, openExternal = null) }

    fun togglePreview() = _state.update { it.copy(preview = !it.preview) }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun launch(action: String, block: suspend () -> Unit) =
        launchReporting(action, { message -> _state.update { it.copy(loading = false, error = message) } }, block)
}
