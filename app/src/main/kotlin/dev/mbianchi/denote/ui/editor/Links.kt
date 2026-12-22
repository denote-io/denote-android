package dev.mbianchi.denote.ui.editor

import java.net.URLDecoder
import java.net.URLEncoder

/** The scheme rendered `[[wiki links]]` point to, so a tap can find the note they name. */
private const val NOTE_SCHEME = "denote-note:"
private val scheme = Regex("""\A[a-zA-Z][a-zA-Z0-9+.-]*:""")
private const val NOTE_EXTENSION = ".md"

/** Where a tapped link leads. */
sealed interface LinkTarget {
    /** A note in the same vault, by its vault-relative path. */
    data class Note(val path: String) : LinkTarget

    /** A note link that names no note in the vault. */
    data class Missing(val name: String) : LinkTarget

    /** Anything with a scheme, opened by another app. */
    data class External(val uri: String) : LinkTarget

    /** A link within the open note, such as `#heading`. */
    data object Ignored : LinkTarget
}

/** Whether [uri] leaves the app: it has a scheme other than the one of rendered wiki links. */
fun isExternal(uri: String): Boolean = !uri.startsWith(NOTE_SCHEME) && scheme.containsMatchIn(uri)

/** The link a rendered `[[target]]` points to. */
fun noteLinkUri(target: String): String =
    NOTE_SCHEME + URLEncoder.encode(target, "UTF-8").replace("+", "%20")

/**
 * Resolves a tapped [uri] in the note at [from] against the vault's [notes], all vault-relative paths.
 * Wiki links match a path or, like Obsidian, a note name in any folder, preferring [from]'s folder.
 * Other links without a scheme are paths relative to [from]'s folder, or to the vault with a leading `/`.
 */
fun resolveLink(uri: String, from: String, notes: Collection<String>): LinkTarget {
    if (uri.startsWith(NOTE_SCHEME)) {
        val target = decode(uri.removePrefix(NOTE_SCHEME)).trim().trimStart('/')
        if (target.isEmpty()) return LinkTarget.Ignored
        return findByName(target, from, notes)?.let { note(it, from) } ?: LinkTarget.Missing(target)
    }
    if (isExternal(uri)) return LinkTarget.External(uri)

    val path = decode(uri.substringBefore('#').substringBefore('?'))
    if (path.isBlank()) return LinkTarget.Ignored
    val folder = if (path.startsWith('/')) "" else from.substringBeforeLast('/', "")
    val resolved = normalize(folder, path) ?: return LinkTarget.Missing(path)
    return listOf(resolved, resolved + NOTE_EXTENSION).firstOrNull { it in notes }?.let { note(it, from) }
        ?: LinkTarget.Missing(path)
}

private fun note(path: String, from: String) = if (path == from) LinkTarget.Ignored else LinkTarget.Note(path)

private fun findByName(target: String, from: String, notes: Collection<String>): String? {
    fun key(path: String) = path.lowercase().removeSuffix(NOTE_EXTENSION)
    val wanted = key(target)
    val folder = from.substringBeforeLast('/', "")
    return notes
        .filter { key(it) == wanted || key(it).endsWith("/$wanted") }
        .minWithOrNull(compareBy<String> { it.substringBeforeLast('/', "") != folder }.thenBy { it.count { c -> c == '/' } })
}

/** Joins [path] to [folder], resolving `.` and `..`. Null when it leaves the vault. */
private fun normalize(folder: String, path: String): String? {
    val parts = ArrayDeque<String>()
    for (part in ("$folder/$path").split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull() ?: return null
            else -> parts.addLast(part)
        }
    }
    return parts.joinToString("/").ifEmpty { null }
}

private fun decode(text: String): String =
    runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

/** Remembers whether to ask before a link leaves the app. */
interface LinkMemory {
    var askBeforeOpening: Boolean
}
