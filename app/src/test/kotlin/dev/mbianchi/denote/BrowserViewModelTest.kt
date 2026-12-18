package dev.mbianchi.denote

import dev.mbianchi.denote.bridge.BridgeException
import dev.mbianchi.denote.ui.browser.BrowserViewModel
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val bridge = FakeBridge().apply {
        folders += "Projects"
        files["zebra.md"] = "stripes"
        files["Apple.md"] = "fruit"
        files["Projects/Plan.md"] = "ship the demo"
    }
    private var changes = 0

    private fun browser() = BrowserViewModel(
        bridge = { bridge },
        vault = "/vaults/Demo",
        onChanged = { changes++ },
        today = { LocalDate.of(2026, 1, 15) },
    )

    @Test
    fun listsFoldersFirstThenFilesByName() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()

        assertEquals(listOf("Projects", "Apple.md", "zebra.md"), browser.state.value.children.map { it.name })
    }

    @Test
    fun opensFoldersAndGoesBackUp() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()

        browser.openFolder("Projects")
        assertEquals(listOf("Plan.md"), browser.state.value.children.map { it.name })

        assertTrue(browser.up())
        assertEquals("", browser.state.value.folder)
        assertFalse(browser.up())
    }

    @Test
    fun createsNotesInTheOpenFolderAndRequestsSync() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()
        browser.openFolder("Projects")

        browser.createNote("Retro ")
        advanceUntilIdle()

        assertTrue("Projects/Retro.md" in bridge.files)
        assertEquals("Projects/Retro.md", browser.state.value.created)
        assertEquals(1, changes)
    }

    @Test
    fun keepsAnExplicitExtension() = runTest(main.dispatcher) {
        val browser = browser()
        browser.createNote("todo.txt")
        advanceUntilIdle()

        assertTrue("todo.txt" in bridge.files)
    }

    @Test
    fun renamesWithinTheSameFolder() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()
        val plan = bridge.entries("").first { it.path == "Projects/Plan.md" }

        browser.rename(plan, "Roadmap.md")
        advanceUntilIdle()

        assertTrue("Projects/Roadmap.md" in bridge.files)
        assertFalse("Projects/Plan.md" in bridge.files)
    }

    @Test
    fun trashRemovesTheEntryAndSaysSo() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()
        val apple = browser.state.value.children.first { it.name == "Apple.md" }

        browser.trash(apple)
        advanceUntilIdle()

        assertFalse(browser.state.value.children.any { it.name == "Apple.md" })
        assertEquals("Apple.md moved to trash", browser.state.value.notice)
    }

    @Test
    fun capturesIntoTodaysDailyNote() = runTest(main.dispatcher) {
        val browser = browser()
        browser.capture("call the plumber")
        advanceUntilIdle()

        assertEquals("call the plumber\n", bridge.files["Daily/2026-01-15.md"])
        assertEquals(1, changes)
    }

    @Test
    fun searchIsDebouncedToTheLastQuery() = runTest(main.dispatcher) {
        val browser = browser()
        browser.setQuery("s")
        browser.setQuery("ship")
        advanceUntilIdle()

        assertEquals(listOf("search:ship"), bridge.calls.filter { it.startsWith("search") })
        assertEquals(listOf("Projects/Plan.md"), browser.state.value.hits.map { it.path })
        assertFalse(browser.state.value.searching)
    }

    @Test
    fun clearingTheQueryClearsResults() = runTest(main.dispatcher) {
        val browser = browser()
        browser.setQuery("ship")
        advanceUntilIdle()
        browser.setQuery("")

        assertTrue(browser.state.value.hits.isEmpty())
    }

    @Test
    fun reloadsWhenSyncAppliesChanges() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()
        browser.reloadIfSyncApplied()

        bridge.syncWrites("FromLaptop.md", "hello")
        browser.reloadIfSyncApplied()

        assertTrue(browser.state.value.children.any { it.name == "FromLaptop.md" })
    }

    @Test
    fun leavesAFolderThatSyncRemoved() = runTest(main.dispatcher) {
        val browser = browser()
        browser.refresh()
        advanceUntilIdle()
        browser.openFolder("Projects")

        bridge.folders.clear()
        browser.refresh()
        advanceUntilIdle()

        assertEquals("", browser.state.value.folder)
    }

    @Test
    fun aFailureIsShownAndDoesNotRequestSync() = runTest(main.dispatcher) {
        val browser = browser()
        bridge.failNext = BridgeException("conflict", "A file with that name already exists")
        browser.createNote("Apple")
        advanceUntilIdle()

        assertEquals("A file with that name already exists", browser.state.value.error)
        assertNull(browser.state.value.created)
        assertEquals(0, changes)
    }
}
