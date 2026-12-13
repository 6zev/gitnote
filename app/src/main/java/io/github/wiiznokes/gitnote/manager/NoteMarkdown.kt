package io.github.wiiznokes.gitnote.manager

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Rewriting note markdown for display (package C). The stored file always
 * keeps the portable syntax (`[[wikilink]]`, `#tag`, relative attachment
 * paths); only the preview copy is rewritten into ordinary markdown links
 * with `gitnote-*://` destinations that the UI intercepts:
 *
 * - `gitnote-note://<encoded target>` — open (or offer to create) a note
 * - `gitnote-tag://<tag>` — filter the grid by tag
 * - `gitnote-file://<encoded repo-relative path>` — open an attachment
 *   with an external app
 *
 * Code spans/blocks are never rewritten (see [maskMarkdownNoise] offsets:
 * every replacement below is located on the masked text).
 */

const val NOTE_LINK_SCHEME = "gitnote-note"
const val TAG_LINK_SCHEME = "gitnote-tag"
const val FILE_LINK_SCHEME = "gitnote-file"

fun encodeLinkPayload(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

fun decodeLinkPayload(value: String): String =
    try {
        URLDecoder.decode(value, Charsets.UTF_8.name())
    } catch (_: Exception) {
        value
    }

private data class Replacement(val start: Int, val end: Int, val text: String)

private fun applyReplacements(content: String, replacements: List<Replacement>): String {
    if (replacements.isEmpty()) return content
    val builder = StringBuilder(content)
    for (replacement in replacements.sortedByDescending { it.start }) {
        builder.replace(replacement.start, replacement.end, replacement.text)
    }
    return builder.toString()
}

private fun escapeLinkText(text: String): String =
    text.replace("[", "\\[").replace("]", "\\]")

/**
 * Preview copy of [content] for the note at [notePath].
 * [unresolvedTargets] holds raw wikilink targets known to have no note yet:
 * they are marked so the reader can tell before tapping.
 */
fun preprocessForPreview(
    content: String,
    notePath: String,
    unresolvedTargets: Set<String> = emptySet(),
): String {
    val frontmatter = parseFrontmatter(content)
    val body = if (frontmatter != null) content.substring(frontmatter.bodyStart) else content
    val replacements = mutableListOf<Replacement>()

    for (link in parseWikiLinks(body)) {
        val replacement = when {
            link.embed && isImageFileName(link.target) -> {
                // ![[assets/photo.jpg]] -> ordinary markdown image; the
                // image transformer resolves it against the repository
                val destination = link.target.trim('/')
                val safe = if (destination.any { it.isWhitespace() }) {
                    "<$destination>"
                } else {
                    destination
                }
                "![${escapeLinkText(link.display)}]($safe)"
            }
            link.embed -> {
                // embed of a non-image file/note: link to it
                val resolved = resolveRelativeDestination(notePath, link.target)
                if (resolved != null && !isNoteFileName(resolved)) {
                    "[${escapeLinkText(link.display)}]" +
                        "($FILE_LINK_SCHEME://${encodeLinkPayload(resolved)})"
                } else {
                    wikiNoteLink(link, unresolvedTargets)
                }
            }
            else -> wikiNoteLink(link, unresolvedTargets)
        }
        replacements.add(Replacement(link.start, link.end, replacement))
    }

    for (reference in parseMarkdownReferences(body)) {
        if (reference.isImage) continue
        if (isRemoteDestination(reference.destination)) continue
        if (reference.destination.startsWith("#")) continue
        val resolved = resolveRelativeDestination(notePath, reference.destination)
            ?: continue
        val replacement = if (isNoteFileName(resolved)) {
            "[${escapeLinkText(reference.alt.ifBlank { resolved })}]" +
                "($NOTE_LINK_SCHEME://${encodeLinkPayload(resolved)})"
        } else {
            "[${escapeLinkText(reference.alt.ifBlank { resolved.substringAfterLast('/') })}]" +
                "($FILE_LINK_SCHEME://${encodeLinkPayload(resolved)})"
        }
        replacements.add(Replacement(reference.start, reference.end, replacement))
    }

    val wikiRanges = replacements.map { it.start until it.end }
    for ((range, tag) in findInlineTags(body)) {
        if (wikiRanges.any { range.first in it }) continue
        replacements.add(
            Replacement(
                range.first,
                range.last + 1,
                "[#$tag]($TAG_LINK_SCHEME://$tag)",
            )
        )
    }

    return applyReplacements(body, replacements)
}

private fun wikiNoteLink(link: WikiLink, unresolvedTargets: Set<String>): String {
    val missing = link.target in unresolvedTargets
    val display = if (missing) "${link.display} (not created)" else link.display
    return "[${escapeLinkText(display)}]" +
        "($NOTE_LINK_SCHEME://${encodeLinkPayload(link.target)})"
}

fun isNoteFileName(name: String): Boolean {
    val extension = name.substringAfterLast('.', missingDelimiterValue = "")
    return extension.equals("md", ignoreCase = true) ||
        extension.equals("markdown", ignoreCase = true) ||
        extension.equals("txt", ignoreCase = true)
}

/**
 * Grid/list card copy: wikilinks become their display text, images are
 * dropped (the card shows a thumbnail instead), frontmatter is hidden and
 * ordinary links keep only their text, so a card never shows raw syntax
 * or a broken-image placeholder.
 */
fun preprocessForGrid(content: String): String {
    val frontmatter = parseFrontmatter(content)
    val body = if (frontmatter != null) content.substring(frontmatter.bodyStart) else content
    val replacements = mutableListOf<Replacement>()

    for (link in parseWikiLinks(body)) {
        replacements.add(
            Replacement(
                link.start,
                link.end,
                if (link.embed) "" else escapeLinkText(link.display),
            )
        )
    }
    for (reference in parseMarkdownReferences(body)) {
        replacements.add(
            Replacement(
                reference.start,
                reference.end,
                if (reference.isImage) "" else escapeLinkText(reference.alt),
            )
        )
    }
    return applyReplacements(body, replacements)
}
