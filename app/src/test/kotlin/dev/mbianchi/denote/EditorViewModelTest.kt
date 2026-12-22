package dev.mbianchi.denote

import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.ui.editor.EditorViewModel
import dev.mbianchi.denote.ui.editor.LinkMemory
import dev.mbianchi.denote.ui.editor.noteLinkUri
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val bridge = FakeBridge().apply { files["Ideas.md"] = "first draft" }
    private var saves = 0
    private val links = object : LinkMemory {
        override var askBeforeOpening = true
    }

    private fun editor() = EditorViewModel({ bridge }, "/vaults/Demo", "Ideas.md", onSaved = { saves++ }, links = links)

    private fun EditorViewModel.type(content: String) = edit(content, state.value.loads)

    @Test
    fun opensANoteRendered() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        assertTrue(editor.state.value.preview)
    }

    @Test
    fun opensAnEmptyNoteForTyping() = runTest(main.dispatcher) {
        bridge.files["Ideas.md"] = "  \n"
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        assertFalse(editor.state.value.preview)
    }

    @Test
    fun aSyncedReloadKeepsTheChosenMode() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()
        editor.togglePreview()

        editor.takeTheirs()
        advanceUntilIdle()

        assertFalse(editor.state.value.preview)
    }

    @Test
    fun theEmptyFieldDoesNotOverwriteANoteThatLoadedFirst() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        editor.edit("", load = 0)
        editor.flush()
        advanceUntilIdle()

        assertEquals("first draft", editor.state.value.content)
        assertEquals("first draft", bridge.files["Ideas.md"])
        assertEquals(0, saves)
    }

    @Test
    fun nothingIsWrittenBeforeTheNoteWasRead() = runTest(main.dispatcher) {
        val editor = editor()
        editor.edit("text restored by Android", load = 0)
        editor.flush()
        advanceUntilIdle()

        assertEquals("first draft", bridge.files["Ideas.md"])
    }

    @Test
    fun autosavesAfterTypingPauses() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        editor.type("first draft, edited")
        advanceTimeBy(500)
        assertEquals("first draft", bridge.files["Ideas.md"])
        assertTrue(editor.state.value.dirty)

        advanceUntilIdle()
        assertEquals("first draft, edited", bridge.files["Ideas.md"])
        assertFalse(editor.state.value.dirty)
        assertEquals(1, saves)
    }

    @Test
    fun typingRestartsTheAutosaveTimer() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        editor.type("a")
        advanceTimeBy(700)
        editor.type("ab")
        advanceTimeBy(700)
        assertEquals("first draft", bridge.files["Ideas.md"])

        advanceUntilIdle()
        assertEquals("ab", bridge.files["Ideas.md"])
        assertEquals(1, bridge.calls.count { it == "write:Ideas.md" })
    }

    @Test
    fun flushSavesWithoutWaiting() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        editor.type("leaving now")
        editor.flush()
        main.dispatcher.scheduler.runCurrent()

        assertEquals("leaving now", bridge.files["Ideas.md"])
    }

    @Test
    fun aSyncedChangeUnderUnsavedEditsBecomesAConflict() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        editor.type("my phone text")
        bridge.syncWrites("Ideas.md", "laptop text")
        advanceUntilIdle()

        assertTrue(editor.state.value.conflict)
        assertEquals("laptop text", bridge.files["Ideas.md"])
        assertEquals("my phone text", editor.state.value.content)
        assertEquals(0, saves)
    }

    @Test
    fun keepMineOverwritesTheSyncedVersion() = runTest(main.dispatcher) {
        val editor = conflicted()

        editor.keepMine()
        advanceUntilIdle()

        assertEquals("my phone text", bridge.files["Ideas.md"])
        assertFalse(editor.state.value.conflict)
        assertFalse(editor.state.value.dirty)
    }

    @Test
    fun takeTheirsLoadsTheSyncedVersion() = runTest(main.dispatcher) {
        val editor = conflicted()
        val loads = editor.state.value.loads

        editor.takeTheirs()
        advanceUntilIdle()

        assertEquals("laptop text", editor.state.value.content)
        assertEquals(loads + 1, editor.state.value.loads)
        assertFalse(editor.state.value.conflict)
    }

    @Test
    fun reloadsACleanNoteWhenSyncAppliesChanges() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()
        editor.reloadIfSyncApplied()

        bridge.syncWrites("Ideas.md", "laptop text")
        editor.reloadIfSyncApplied()

        assertEquals("laptop text", editor.state.value.content)
    }

    @Test
    fun keepsUnsavedTextWhenSyncAppliesChanges() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()
        editor.reloadIfSyncApplied()

        editor.type("my phone text")
        bridge.syncWrites("Other.md", "unrelated")
        editor.reloadIfSyncApplied()

        assertEquals("my phone text", editor.state.value.content)
    }

    @Test
    fun aFailedSaveKeepsTheTextAndReportsTheError() = runTest(main.dispatcher) {
        val editor = editor()
        editor.load()
        advanceUntilIdle()

        bridge.failNext = BridgeException("io", "The disk is full")
        editor.type("unsaved text")
        advanceUntilIdle()

        assertEquals("The disk is full", editor.state.value.error)
        assertTrue(editor.state.value.dirty)
        assertEquals("unsaved text", editor.state.value.content)
    }

    @Test
    fun reportsAMissingNote() = runTest(main.dispatcher) {
        val editor = EditorViewModel({ bridge }, "/vaults/Demo", "Gone.md", onSaved = {}, links = links)
        editor.load()
        advanceUntilIdle()

        assertNotNull(editor.state.value.error)
        assertFalse(editor.state.value.loading)
    }

    @Test
    fun aLinkToAnotherNoteOpensIt() = runTest(main.dispatcher) {
        bridge.files["Projects/Garden plan.md"] = "beds"
        val editor = loaded()

        editor.openLink(noteLinkUri("Garden plan"))
        advanceUntilIdle()

        assertEquals("Projects/Garden plan.md", editor.state.value.openNote)
        editor.consumeLink()
        assertNull(editor.state.value.openNote)
    }

    @Test
    fun aLinkToAMissingNoteSaysSo() = runTest(main.dispatcher) {
        val editor = loaded()

        editor.openLink(noteLinkUri("Nowhere"))
        advanceUntilIdle()

        assertNull(editor.state.value.openNote)
        assertEquals("No note named Nowhere in this vault", editor.state.value.error)
    }

    @Test
    fun anExternalLinkAsksFirst() = runTest(main.dispatcher) {
        val editor = loaded()

        editor.openLink("https://example.com")
        advanceUntilIdle()
        assertEquals("https://example.com", editor.state.value.confirmLink)
        assertNull(editor.state.value.openExternal)

        editor.cancelLink()
        assertNull(editor.state.value.confirmLink)
        assertNull(editor.state.value.openExternal)
    }

    @Test
    fun aConfirmedExternalLinkOpens() = runTest(main.dispatcher) {
        val editor = loaded()
        editor.openLink("https://example.com")
        advanceUntilIdle()

        editor.confirmLink(dontAskAgain = false)

        assertNull(editor.state.value.confirmLink)
        assertEquals("https://example.com", editor.state.value.openExternal)
        assertTrue(links.askBeforeOpening)
    }

    @Test
    fun dontAskAgainOpensLaterLinksDirectly() = runTest(main.dispatcher) {
        val editor = loaded()
        editor.openLink("https://example.com")
        advanceUntilIdle()
        editor.confirmLink(dontAskAgain = true)
        editor.consumeLink()

        editor.openLink("https://example.org")
        advanceUntilIdle()

        assertFalse(links.askBeforeOpening)
        assertNull(editor.state.value.confirmLink)
        assertEquals("https://example.org", editor.state.value.openExternal)
    }

    private fun TestScope.loaded(): EditorViewModel {
        val editor = editor()
        editor.load()
        advanceUntilIdle()
        return editor
    }

    private fun TestScope.conflicted(): EditorViewModel {
        val editor = editor()
        editor.load()
        advanceUntilIdle()
        editor.type("my phone text")
        bridge.syncWrites("Ideas.md", "laptop text")
        advanceUntilIdle()
        return editor
    }
}
