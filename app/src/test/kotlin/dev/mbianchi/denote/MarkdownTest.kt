package dev.mbianchi.denote

import dev.mbianchi.denote.ui.editor.MarkdownKind
import dev.mbianchi.denote.ui.editor.MarkdownSpan
import dev.mbianchi.denote.ui.editor.markdownSpans
import dev.mbianchi.denote.ui.editor.renderableMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun hidesFrontMatterInTheRenderedNote() {
        val note = "---\ntitle: Ideas\ntags: [a, b]\n---\n# Ideas\n\nBody"
        assertEquals("# Ideas\n\nBody", renderableMarkdown(note))
    }

    @Test
    fun keepsAThematicBreakThatIsNotFrontMatter() {
        val note = "Intro\n\n---\n\nMore"
        assertEquals(note, renderableMarkdown(note))
    }

    @Test
    fun keepsAnUnclosedFrontMatterFence() {
        val note = "---\nnot closed"
        assertEquals(note, renderableMarkdown(note))
    }

    @Test
    fun turnsWikiLinksIntoLinksNamedByTheirLabel() {
        val note = "See [[Projects/Garden plan.md]] and [[Ideas|my ideas]] or ![[Daily#Tasks]]."
        assertEquals(
            "See [Garden plan](denote-note:Projects%2FGarden%20plan.md) and " +
                "[my ideas](denote-note:Ideas) or [Daily](denote-note:Daily).",
            renderableMarkdown(note),
        )
    }

    @Test
    fun leavesWikiLinksInsideCodeAlone() {
        val note = "Use `[[Note]]` to link.\n\n```\n[[Raw]]\n```"
        assertEquals(note, renderableMarkdown(note))
    }

    @Test
    fun marksHeadingsAndTheirHashes() {
        val spans = markdownSpans("## Plan\ntext")
        assertTrue(MarkdownSpan(0, 7, MarkdownKind.Heading2) in spans)
        assertTrue(MarkdownSpan(0, 3, MarkdownKind.Syntax) in spans)
    }

    @Test
    fun aHashWithoutSpaceIsNotAHeading() {
        assertTrue(markdownSpans("#tag").none { it.kind == MarkdownKind.Heading1 })
    }

    @Test
    fun marksBoldItalicAndInlineCode() {
        val text = "a **bold** b *it* c `code`"
        val spans = markdownSpans(text)
        assertTrue(MarkdownSpan(2, 10, MarkdownKind.Bold) in spans)
        assertTrue(MarkdownSpan(13, 17, MarkdownKind.Italic) in spans)
        assertTrue(MarkdownSpan(20, 26, MarkdownKind.Code) in spans)
    }

    @Test
    fun doesNotStyleMarkdownInsideInlineCode() {
        val spans = markdownSpans("`**not bold**`")
        assertTrue(spans.none { it.kind == MarkdownKind.Bold })
    }

    @Test
    fun marksFencedCodeBlocksWithoutStylingTheirContent() {
        val text = "```kotlin\n# not a heading\n```\nafter"
        val spans = markdownSpans(text)
        assertTrue(MarkdownSpan(0, 29, MarkdownKind.Code) in spans)
        assertTrue(spans.none { it.kind == MarkdownKind.Heading1 })
    }

    @Test
    fun marksLinksWikiLinksQuotesAndListMarkers() {
        val text = "- [site](https://x.y) [[Note]]\n> quoted"
        val spans = markdownSpans(text)
        assertTrue(MarkdownSpan(0, 1, MarkdownKind.Syntax) in spans)
        assertTrue(MarkdownSpan(2, 21, MarkdownKind.Link) in spans)
        assertTrue(MarkdownSpan(22, 30, MarkdownKind.Link) in spans)
        assertTrue(MarkdownSpan(31, 39, MarkdownKind.Quote) in spans)
    }

    @Test
    fun marksFrontMatterAsSyntax() {
        val text = "---\ntitle: x\n---\nbody"
        assertTrue(MarkdownSpan(0, 16, MarkdownKind.Syntax) in markdownSpans(text))
    }

    @Test
    fun spansStayInsideTheText() {
        val text = "**open\n# \n`tick\n```\nunclosed"
        markdownSpans(text).forEach { assertTrue(it.start in 0..it.end && it.end <= text.length) }
    }
}
