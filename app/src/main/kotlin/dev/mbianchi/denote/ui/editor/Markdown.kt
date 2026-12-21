package dev.mbianchi.denote.ui.editor

enum class MarkdownKind { Heading1, Heading2, Heading3, Heading4, Heading5, Heading6, Bold, Italic, Code, Link, Quote, Syntax }

/** A styled range of a note's raw text, [start] inclusive and [end] exclusive. */
data class MarkdownSpan(val start: Int, val end: Int, val kind: MarkdownKind)

private val frontMatter = Regex("""\A---[ \t]*\r?\n(?:[\s\S]*?\r?\n)?---[ \t]*(?=\r?\n|\z)""")
private val fence = Regex("""(?m)^(```|~~~)[^\n]*(?:\n[\s\S]*?(?:^\1[ \t]*$|\z)|\z)""")
private val inlineCode = Regex("""`[^`\n]+`""")
private val heading = Regex("""(?m)^(#{1,6}[ \t]+).*$""")
private val quote = Regex("""(?m)^>.*$""")
private val listMarker = Regex("""(?m)^[ \t]*([-*+]|\d+[.)])(?=[ \t])""")
private val bold = Regex("""\*\*(?!\s)[^\n]+?(?<!\s)\*\*|__(?!\s)[^\n]+?(?<!\s)__""")
private val italic = Regex(
    """(?<![*\\])\*(?![\s*])[^*\n]+?(?<![\s*\\])\*(?!\*)|(?<![\w_])_(?![\s_])[^_\n]+?(?<![\s_])_(?![\w_])""",
)
private val link = Regex("""!?\[[^\]\n]*]\([^)\n]*\)""")
private val wikiLink = Regex("""\[\[([^\]\n]+)]]""")
private val headingKinds = listOf(
    MarkdownKind.Heading1, MarkdownKind.Heading2, MarkdownKind.Heading3,
    MarkdownKind.Heading4, MarkdownKind.Heading5, MarkdownKind.Heading6,
)

/** Ranges where Markdown is literal text: front matter, fenced code and inline code. */
private fun literalRanges(text: String): List<IntRange> {
    val blocks = listOfNotNull(frontMatter.find(text)?.range) + fence.findAll(text).map { it.range }
    val inline = inlineCode.findAll(text).map { it.range }.filter { code -> blocks.none { code.first in it } }
    return blocks + inline
}

private fun List<IntRange>.covers(index: Int) = any { index in it }

/**
 * The note as the preview should render it: without YAML front matter, and with `[[wiki links]]`,
 * which the renderer does not know, shown as their bold label.
 */
fun renderableMarkdown(content: String): String {
    val body = frontMatter.find(content)
        ?.let { content.substring(it.range.last + 1).removePrefix("\r").removePrefix("\n") }
        ?: content
    val literal = literalRanges(body)
    return wikiLink.replace(body) { match ->
        if (literal.covers(match.range.first)) match.value else "**${wikiLabel(match.groupValues[1])}**"
    }
}

private fun wikiLabel(inner: String): String {
    val alias = inner.substringAfter('|', "").trim()
    if (alias.isNotEmpty()) return alias
    return inner.substringBefore('|').substringBefore('#').substringAfterLast('/').removeSuffix(".md").trim()
}

/** Ranges to style while editing raw Markdown, so its structure shows without a preview. */
fun markdownSpans(text: String): List<MarkdownSpan> {
    val spans = mutableListOf<MarkdownSpan>()
    frontMatter.find(text)?.let { spans += MarkdownSpan(it.range.first, it.range.last + 1, MarkdownKind.Syntax) }
    fence.findAll(text).forEach { spans += MarkdownSpan(it.range.first, it.range.last + 1, MarkdownKind.Code) }
    val literal = literalRanges(text)
    inlineCode.findAll(text)
        .filter { code -> literal.none { code.range.first in it && it != code.range } }
        .forEach { spans += MarkdownSpan(it.range.first, it.range.last + 1, MarkdownKind.Code) }

    fun add(regex: Regex, kind: MarkdownKind) = regex.findAll(text)
        .filterNot { literal.covers(it.range.first) }
        .forEach { spans += MarkdownSpan(it.range.first, it.range.last + 1, kind) }

    heading.findAll(text).filterNot { literal.covers(it.range.first) }.forEach { match ->
        val marker = match.groups[1]!!.range
        val level = marker.count { text[it] == '#' }
        spans += MarkdownSpan(match.range.first, match.range.last + 1, headingKinds[level - 1])
        spans += MarkdownSpan(marker.first, marker.last + 1, MarkdownKind.Syntax)
    }
    add(quote, MarkdownKind.Quote)
    listMarker.findAll(text).filterNot { literal.covers(it.range.first) }.forEach { match ->
        val marker = match.groups[1]!!.range
        spans += MarkdownSpan(marker.first, marker.last + 1, MarkdownKind.Syntax)
    }
    add(bold, MarkdownKind.Bold)
    add(italic, MarkdownKind.Italic)
    add(link, MarkdownKind.Link)
    add(wikiLink, MarkdownKind.Link)
    return spans
}
