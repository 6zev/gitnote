package io.github.wiiznokes.gitnote.manager

/**
 * Pure parsing / resolution logic for wikilinks, tags, frontmatter and
 * attachment references (package C). Kept free of Android types so it can be
 * unit tested on the JVM.
 *
 * Everything here works on the raw markdown text. Code (fenced blocks and
 * inline spans), link destinations and URLs are masked out before scanning
 * so a `#tag` or `[[link]]` written inside code is never indexed, and a
 * markdown heading (`# Title`) is never mistaken for a tag.
 */

/* ---------------------------------------------------------------------- */
/*  wikilinks                                                              */
/* ---------------------------------------------------------------------- */

/**
 * One `[[target]]` / `[[target|alias]]` / `[[target#heading]]` occurrence.
 * [embed] is true for `![[file]]` (Obsidian-style embed).
 */
data class WikiLink(
    val rawTarget: String,
    val alias: String?,
    val embed: Boolean,
    val start: Int,
    val end: Int,
) {
    /** Target without the `#heading` anchor, trimmed. */
    val target: String get() = rawTarget.substringBefore('#').trim()

    /** What the reader sees: the alias, else the target name. */
    val display: String
        get() = alias?.takeIf { it.isNotBlank() }
            ?: target.substringAfterLast('/').ifBlank { rawTarget.trim() }

    /** Lowercase file name without extension, used as an index key. */
    val targetNameKey: String get() = noteNameKey(target)

    /** Lowercase path without extension when the target has a folder part. */
    val targetHintKey: String?
        get() = target.takeIf { it.contains('/') }?.let { notePathKey(it) }
}

private val WIKILINK_REGEX =
    Regex("""(!?)\[\[([^\[\]|]+)(?:\|([^\[\]]+))?]]""")

/** All wikilinks in [content], outside code spans/blocks and frontmatter. */
fun parseWikiLinks(content: String): List<WikiLink> =
    parseWikiLinksMasked(maskMarkdownNoise(content))

internal fun parseWikiLinksMasked(masked: String): List<WikiLink> {
    return WIKILINK_REGEX.findAll(masked).mapNotNull { match ->
        val rawTarget = match.groupValues[2]
        if (rawTarget.isBlank()) return@mapNotNull null
        WikiLink(
            rawTarget = rawTarget,
            alias = match.groupValues[3].takeIf { it.isNotEmpty() },
            embed = match.groupValues[1] == "!",
            start = match.range.first,
            end = match.range.last + 1,
        )
    }.toList()
}

/** Lowercase note name (no folder, no extension) used for matching. */
fun noteNameKey(pathOrName: String): String =
    pathOrName.trim().substringAfterLast('/')
        .substringBeforeLast('.', missingDelimiterValue = pathOrName.trim().substringAfterLast('/'))
        .lowercase()

/** Lowercase repository-relative path without extension. */
fun notePathKey(relativePath: String): String {
    val clean = relativePath.trim().trim('/')
    val folder = clean.substringBeforeLast('/', missingDelimiterValue = "")
    val name = clean.substringAfterLast('/')
        .substringBeforeLast('.', missingDelimiterValue = clean.substringAfterLast('/'))
    return if (folder.isEmpty()) name.lowercase() else "$folder/$name".lowercase()
}

sealed interface WikiResolution {
    data class Resolved(val relativePath: String) : WikiResolution
    data class Ambiguous(val candidates: List<String>) : WikiResolution
    data object Unresolved : WikiResolution
}

/**
 * Resolve a wikilink [target] written in the note at [sourcePath] against
 * the indexed note [candidatePaths] (repository-relative, with extension).
 *
 * Rules, in order:
 * 1. an explicit path target (`folder/Name`) matching a note path wins;
 * 2. a note with the same name in the same folder as the source wins;
 * 3. a single note with that name anywhere wins;
 * 4. several notes with that name and no better rule: [WikiResolution.Ambiguous]
 *    so the UI can ask instead of guessing.
 */
fun resolveWikiTarget(
    target: String,
    sourcePath: String,
    candidatePaths: List<String>,
): WikiResolution {
    val cleanTarget = target.substringBefore('#').trim().trim('/')
    if (cleanTarget.isEmpty()) return WikiResolution.Unresolved

    val nameKey = noteNameKey(cleanTarget)
    val sameName = candidatePaths.filter { noteNameKey(it) == nameKey }
    if (sameName.isEmpty()) return WikiResolution.Unresolved

    if (cleanTarget.contains('/')) {
        val hintKey = notePathKey(cleanTarget)
        sameName.firstOrNull { notePathKey(it) == hintKey }
            ?.let { return WikiResolution.Resolved(it) }
        // a path target that matches nothing exactly is unresolved, even if
        // the bare name exists elsewhere: the author pointed at a folder
        return WikiResolution.Unresolved
    }

    val sourceFolder = sourcePath.substringBeforeLast('/', missingDelimiterValue = "")
    sameName.firstOrNull {
        it.substringBeforeLast('/', missingDelimiterValue = "") == sourceFolder
    }?.let { return WikiResolution.Resolved(it) }

    return if (sameName.size == 1) {
        WikiResolution.Resolved(sameName.single())
    } else {
        WikiResolution.Ambiguous(
            sameName.sortedWith(compareBy({ it.count { ch -> ch == '/' } }, { it.lowercase() }))
        )
    }
}

/**
 * Where an unresolved wikilink should be created: next to the source note
 * for a bare name, at the written path for a folder target. The name is
 * sanitized like a shared-note title; [extension] has no dot.
 */
fun unresolvedWikiNotePath(target: String, sourcePath: String, extension: String): String {
    val cleanTarget = target.substringBefore('#').trim().trim('/')
    val folder = if (cleanTarget.contains('/')) {
        validateRelativeFolder(cleanTarget.substringBeforeLast('/'))
            ?: sourcePath.substringBeforeLast('/', missingDelimiterValue = "")
    } else {
        sourcePath.substringBeforeLast('/', missingDelimiterValue = "")
    }
    val name = sanitizeNoteTitle(
        cleanTarget.substringAfterLast('/').substringBeforeLast(
            '.',
            missingDelimiterValue = cleanTarget.substringAfterLast('/')
        ),
        fallback = "Untitled",
    )
    return if (folder.isEmpty()) "$name.$extension" else "$folder/$name.$extension"
}

/**
 * Editor autocomplete context: when the cursor sits inside an unfinished
 * `[[query` (no closing `]]`, no newline), returns the offset of `[[` and
 * the query typed so far. Null otherwise.
 */
fun wikiQueryAtCursor(text: String, cursor: Int): Pair<Int, String>? {
    if (cursor < 2 || cursor > text.length) return null

    // Scan backwards from the caret instead of copying everything before
    // it: this runs on every caret move, and on a long note the copy was
    // O(note size) per move. A query cannot contain a newline or a
    // bracket, so the first such character decides.
    val limit = maxOf(0, cursor - 1024)
    var i = cursor - 1
    while (i >= limit) {
        when (text[i]) {
            '\n', ']' -> return null
            '[' -> {
                // the second bracket of the opening `[[`
                if (i > 0 && text[i - 1] == '[') {
                    return (i - 1) to text.substring(i + 1, cursor)
                }
                return null
            }
        }
        i--
    }
    return null
}

/* ---------------------------------------------------------------------- */
/*  tags + frontmatter                                                     */
/* ---------------------------------------------------------------------- */

/**
 * A tag body: starts with a letter/underscore (so `#123` and issue numbers
 * are not tags), then letters, digits, `_`, `-` and `/` for nested tags
 * (`#parent/child`). Trailing `-`/`/` are trimmed by the caller regex.
 */
private val TAG_REGEX =
    Regex("""(?<![\p{L}\p{N}_#/-])#([\p{L}_][\p{L}\p{N}_/-]*[\p{L}\p{N}_]|[\p{L}_])""")

/** Normalize a tag as written (`#Work/Project`) to its index key. */
fun normalizeTag(raw: String): String =
    raw.trim().trimStart('#').trim('/').lowercase()

/** True when [query] (search box input) is exactly one `#tag`. */
fun tagFromSearchQuery(query: String): String? {
    val trimmed = query.trim()
    if (!trimmed.startsWith('#') || trimmed.any { it.isWhitespace() }) return null
    val tag = normalizeTag(trimmed)
    return tag.takeIf { it.isNotEmpty() && TAG_REGEX.matches("#$it") }
}

/**
 * The YAML frontmatter block at the very start of [content], or null.
 * Returns the inner lines and the offset where the body starts.
 */
data class Frontmatter(val lines: List<String>, val bodyStart: Int)

fun parseFrontmatter(content: String): Frontmatter? {
    if (!content.startsWith("---")) return null
    val firstLineEnd = content.indexOf('\n')
    if (firstLineEnd < 0) return null
    if (content.substring(0, firstLineEnd).trim() != "---") return null

    var pos = firstLineEnd + 1
    val lines = mutableListOf<String>()
    while (pos <= content.length) {
        val lineEnd = content.indexOf('\n', pos).let { if (it < 0) content.length else it }
        val line = content.substring(pos, lineEnd).trimEnd('\r')
        if (line.trim() == "---" || line.trim() == "...") {
            return Frontmatter(lines, minOf(lineEnd + 1, content.length))
        }
        lines.add(line)
        if (lineEnd >= content.length) return null
        pos = lineEnd + 1
    }
    return null
}

/** Tags declared in frontmatter: `tags: [a, b]`, `tags: a`, or a `- item` list. */
fun frontmatterTags(content: String): Set<String> {
    val frontmatter = parseFrontmatter(content) ?: return emptySet()
    val tags = mutableSetOf<String>()
    var inTagList = false
    for (line in frontmatter.lines) {
        val trimmed = line.trim()
        val keyMatch = Regex("""^(tags?)\s*:\s*(.*)$""").find(trimmed)
        if (keyMatch != null) {
            val value = keyMatch.groupValues[2].trim()
            inTagList = value.isEmpty()
            if (value.isNotEmpty()) {
                value.trim('[', ']')
                    .split(',', ' ')
                    .map { normalizeTag(it.trim().trim('"', '\'')) }
                    .filter { it.isNotEmpty() }
                    .forEach { tags.add(it) }
            }
            continue
        }
        if (inTagList) {
            val item = Regex("""^-\s+(.+)$""").find(trimmed)
            if (item != null) {
                val tag = normalizeTag(item.groupValues[1].trim().trim('"', '\''))
                if (tag.isNotEmpty()) tags.add(tag)
                continue
            }
            if (trimmed.isNotEmpty() && !line.startsWith(' ') && !line.startsWith('\t')) {
                inTagList = false
            }
        }
    }
    return tags
}

/** Inline `#tag` occurrences with their offsets in the original text. */
fun findInlineTags(content: String): List<Pair<IntRange, String>> =
    findInlineTagsMasked(maskMarkdownNoise(content))

internal fun findInlineTagsMasked(masked: String): List<Pair<IntRange, String>> {
    return TAG_REGEX.findAll(masked).map { match ->
        match.range to normalizeTag(match.groupValues[1])
    }.toList()
}

/**
 * Every tag of a note: inline `#tag` (outside code, headings, URLs and
 * link destinations) plus frontmatter tags. Returned normalized
 * (lowercase, no `#`), nested tags kept whole (`parent/child`).
 */
fun parseTags(content: String): Set<String> {
    val tags = frontmatterTags(content).toMutableSet()
    findInlineTags(content).forEach { (_, tag) -> tags.add(tag) }
    return tags
}

/* ---------------------------------------------------------------------- */
/*  attachment / image references                                          */
/* ---------------------------------------------------------------------- */

data class MarkdownReference(
    val alt: String,
    val destination: String,
    val isImage: Boolean,
    val start: Int,
    val end: Int,
)

private val MARKDOWN_LINK_REGEX =
    Regex("""(!?)\[([^\]]*)]\(\s*(<[^>]+>|[^\s)]+)(?:\s+"[^"]*")?\s*\)""")

/** Markdown links/images outside code, in document order. */
fun parseMarkdownReferences(content: String): List<MarkdownReference> =
    parseMarkdownReferencesMasked(
        maskMarkdownNoise(content, maskLinkDestinations = false)
    )

internal fun parseMarkdownReferencesMasked(masked: String): List<MarkdownReference> {
    return MARKDOWN_LINK_REGEX.findAll(masked).map { match ->
        MarkdownReference(
            alt = match.groupValues[2],
            destination = match.groupValues[3].trim('<', '>'),
            isImage = match.groupValues[1] == "!",
            start = match.range.first,
            end = match.range.last + 1,
        )
    }.toList()
}

private val IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "avif", "heic", "heif",
)

fun isImageFileName(name: String): Boolean =
    name.substringAfterLast('.', missingDelimiterValue = "").lowercase() in IMAGE_EXTENSIONS

fun isRemoteDestination(destination: String): Boolean =
    destination.startsWith("http://", ignoreCase = true) ||
        destination.startsWith("https://", ignoreCase = true) ||
        destination.startsWith("data:", ignoreCase = true)

/**
 * Resolve a markdown destination written in the note at [notePath] to a
 * repository-relative path, or null when it is remote, absolute, empty or
 * escapes the repository (`../` above the root). Percent-escapes and
 * Obsidian `![[embed]]` style names are handled by the callers.
 */
fun resolveRelativeDestination(notePath: String, destination: String): String? {
    var dest = destination.trim().trim('<', '>')
    if (dest.isEmpty() || isRemoteDestination(dest)) return null
    dest = dest.substringBefore('#').substringBefore('?')
    dest = percentDecode(dest)
    if (dest.startsWith('/') || dest.startsWith('\\')) return null

    val baseFolder = notePath.substringBeforeLast('/', missingDelimiterValue = "")
    val segments = mutableListOf<String>()
    if (baseFolder.isNotEmpty()) segments.addAll(baseFolder.split('/'))
    for (segment in dest.replace('\\', '/').split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> {
                if (segments.isEmpty()) return null
                segments.removeAt(segments.lastIndex)
            }
            else -> segments.add(segment)
        }
    }
    return segments.joinToString("/").takeIf { it.isNotEmpty() }
}

private fun percentDecode(value: String): String {
    if (!value.contains('%')) return value
    val bytes = mutableListOf<Byte>()
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '%' && i + 2 < value.length) {
            val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (hex != null) {
                bytes.add(hex.toByte())
                i += 3
                continue
            }
        }
        bytes.addAll(ch.toString().toByteArray(Charsets.UTF_8).toList())
        i++
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

/**
 * First local image referenced by a note (markdown image or `![[embed]]`),
 * as a repository-relative path, for grid/list thumbnails.
 */
fun firstImagePath(notePath: String, content: String): String? {
    val candidates = mutableListOf<Pair<Int, String>>()
    for (reference in parseMarkdownReferences(content)) {
        if (!reference.isImage) continue
        val resolved = resolveRelativeDestination(notePath, reference.destination)
            ?: continue
        if (isImageFileName(resolved)) candidates.add(reference.start to resolved)
    }
    for (link in parseWikiLinks(content)) {
        if (!link.embed || !isImageFileName(link.target)) continue
        val resolved = resolveRelativeDestination(notePath, link.target)
            ?: link.target.trim('/')
        candidates.add(link.start to resolved)
    }
    return candidates.minByOrNull { it.first }?.second
}

/* ---------------------------------------------------------------------- */
/*  masking                                                                */
/* ---------------------------------------------------------------------- */

/**
 * Replace the parts of [content] that must not be scanned for links/tags
 * (frontmatter, fenced code, inline code, URLs, and optionally markdown
 * link destinations) with spaces, preserving length and newlines so match
 * offsets stay valid in the original text.
 */
internal fun maskMarkdownNoise(
    content: String,
    maskLinkDestinations: Boolean = true,
): String {
    val chars = content.toCharArray()

    fun mask(start: Int, end: Int) {
        for (i in start until minOf(end, chars.size)) {
            if (chars[i] != '\n') chars[i] = ' '
        }
    }

    parseFrontmatter(content)?.let { mask(0, it.bodyStart) }

    // fenced code blocks ``` / ~~~
    var pos = 0
    var fence: String? = null
    var fenceStart = 0
    while (pos <= content.length) {
        val lineEnd = content.indexOf('\n', pos).let { if (it < 0) content.length else it }
        val line = content.substring(pos, lineEnd).trimStart()
        val fenceMarker = when {
            line.startsWith("```") -> "```"
            line.startsWith("~~~") -> "~~~"
            else -> null
        }
        if (fence == null && fenceMarker != null) {
            fence = fenceMarker
            fenceStart = pos
        } else if (fence != null && fenceMarker == fence) {
            mask(fenceStart, lineEnd)
            fence = null
        }
        if (lineEnd >= content.length) break
        pos = lineEnd + 1
    }
    if (fence != null) mask(fenceStart, content.length)

    val maskedSoFar = String(chars)

    // inline code spans `...` and ``...`` (single line: a stray backtick
    // must not mask half the note)
    for (match in Regex("""(`+)([^\n]*?)\1""").findAll(maskedSoFar)) {
        mask(match.range.first, match.range.last + 1)
    }

    val afterCode = String(chars)

    // bare URLs (their #fragment is not a tag)
    for (match in Regex("""https?://[^\s<>"')]+""").findAll(afterCode)) {
        mask(match.range.first, match.range.last + 1)
    }

    val masked = String(chars)
    return if (maskLinkDestinations) maskLinkDestinations(masked) else masked
}

/** Mask `[text](destination)` destinations, keeping the link text. */
internal fun maskLinkDestinations(masked: String): String {
    val chars = masked.toCharArray()
    // Wikilinks are not matched here (no parentheses follow ]).
    for (match in MARKDOWN_LINK_REGEX.findAll(masked)) {
        val destinationStart = masked.indexOf('(', match.range.first)
        if (destinationStart >= 0) {
            for (i in destinationStart..match.range.last) {
                if (chars[i] != '\n') chars[i] = ' '
            }
        }
    }
    return String(chars)
}

/** Everything the derived index needs from one markdown note. */
data class DerivedNoteIndex(
    val tags: Set<String>,
    val wikiLinks: List<WikiLink>,
    val references: List<MarkdownReference>,
    val firstImagePath: String?,
)

/**
 * Parse tags + wikilinks + markdown references + first image in one pass.
 * Indexing used to call the individual parsers, each masking (copying)
 * the whole note again: ~6 full copies and regex scans per note, on
 * every save and every re-index. Here the note is masked once, the
 * destination-masked variant is derived from that single mask, and each
 * regex runs once.
 */
fun parseDerivedNoteIndex(notePath: String, content: String): DerivedNoteIndex {
    val maskedRefs = maskMarkdownNoise(content, maskLinkDestinations = false)
    val masked = maskLinkDestinations(maskedRefs)
    val wikiLinks = parseWikiLinksMasked(masked)
    val references = parseMarkdownReferencesMasked(maskedRefs)
    val tags = frontmatterTags(content).toMutableSet()
    findInlineTagsMasked(masked).forEach { (_, tag) -> tags.add(tag) }

    var firstImage: Pair<Int, String>? = null
    for (reference in references) {
        if (!reference.isImage) continue
        val resolved = resolveRelativeDestination(notePath, reference.destination)
            ?: continue
        if (isImageFileName(resolved) &&
            (firstImage == null || reference.start < firstImage.first)
        ) {
            firstImage = reference.start to resolved
        }
    }
    for (link in wikiLinks) {
        if (!link.embed || !isImageFileName(link.target)) continue
        val resolved = resolveRelativeDestination(notePath, link.target)
            ?: link.target.trim('/')
        if (firstImage == null || link.start < firstImage.first) {
            firstImage = link.start to resolved
        }
    }

    return DerivedNoteIndex(
        tags = tags,
        wikiLinks = wikiLinks,
        references = references,
        firstImagePath = firstImage?.second,
    )
}
