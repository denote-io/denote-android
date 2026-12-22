package dev.mbianchi.denote

import dev.mbianchi.denote.ui.editor.LinkTarget
import dev.mbianchi.denote.ui.editor.noteLinkUri
import dev.mbianchi.denote.ui.editor.resolveLink
import org.junit.Assert.assertEquals
import org.junit.Test

class LinksTest {
    private val notes = listOf("Ideas.md", "Plan.md", "Projects/a.md", "Projects/Garden plan.md", "Projects/Plan.md", "Projects/b.md")

    private fun resolve(uri: String, from: String = "Projects/a.md") = resolveLink(uri, from, notes)

    @Test
    fun aWikiLinkFindsANoteByNameInAnyFolder() {
        assertEquals(LinkTarget.Note("Projects/Garden plan.md"), resolve(noteLinkUri("garden plan"), from = "Ideas.md"))
    }

    @Test
    fun aWikiLinkWithAPathFindsThatNote() {
        assertEquals(LinkTarget.Note("Projects/Plan.md"), resolve(noteLinkUri("Projects/Plan"), from = "Ideas.md"))
        assertEquals(LinkTarget.Note("Projects/b.md"), resolve(noteLinkUri("projects/b.md"), from = "Ideas.md"))
    }

    @Test
    fun aWikiLinkPrefersTheNoteInTheSameFolder() {
        assertEquals(LinkTarget.Note("Projects/Plan.md"), resolve(noteLinkUri("Plan")))
        assertEquals(LinkTarget.Note("Plan.md"), resolve(noteLinkUri("Plan"), from = "Ideas.md"))
    }

    @Test
    fun aWikiLinkToNoNoteIsMissing() {
        assertEquals(LinkTarget.Missing("Nowhere"), resolve(noteLinkUri("Nowhere")))
    }

    @Test
    fun aRelativeLinkResolvesFromTheNotesFolder() {
        assertEquals(LinkTarget.Note("Projects/b.md"), resolve("b.md"))
        assertEquals(LinkTarget.Note("Ideas.md"), resolve("../Ideas.md"))
        assertEquals(LinkTarget.Note("Ideas.md"), resolve("/Ideas.md"))
        assertEquals(LinkTarget.Note("Projects/Garden plan.md"), resolve("Garden%20plan.md#Beds"))
        assertEquals(LinkTarget.Note("Projects/b.md"), resolve("./b"))
    }

    @Test
    fun aRelativeLinkOutsideTheVaultIsMissing() {
        assertEquals(LinkTarget.Missing("../../x.md"), resolve("../../x.md"))
        assertEquals(LinkTarget.Missing("c.md"), resolve("c.md"))
    }

    @Test
    fun linksWithASchemeAreExternal() {
        assertEquals(LinkTarget.External("https://example.com/a?b=1"), resolve("https://example.com/a?b=1"))
        assertEquals(LinkTarget.External("mailto:someone@example.com"), resolve("mailto:someone@example.com"))
    }

    @Test
    fun linksWithinTheSameNoteAreIgnored() {
        assertEquals(LinkTarget.Ignored, resolve("#Tasks"))
        assertEquals(LinkTarget.Ignored, resolve("a.md#Tasks"))
        assertEquals(LinkTarget.Ignored, resolve(""))
        assertEquals(LinkTarget.Ignored, resolve(noteLinkUri("")))
    }
}
