package io.github.wiiznokes.gitnote.manager

/**
 * Pure editor helpers: find/replace matches, heading/code outline, text
 * statistics and fast-scroll fractions. Kept free of Android/Compose types
 * so they are unit-testable and can run on a background dispatcher for
 * large notes.
 */

/** One outline entry: a markdown heading or a code declaration. */
data class OutlineEntry(
    val level: Int,
    val title: String,
    val offset: Int,
)

private val ATX_HEADING = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")

// class/def/fun/func/function/fn declarations, with optional modifiers.
// Deliberately shallow: this is a jump list, not a parser.
private val CODE_DECLARATION = Regex(
    """^(\s*)(?:(?:public|private|protected|internal|static|final|abstract|open|override|suspend|async|export|default)\s+)*(class|interface|object|enum|struct|trait|impl|def|fun|func|function|fn)\s+([A-Za-z_][A-Za-z0-9_]*)"""
)

/**
 * Outline of [content]. Markdown files list ATX headings outside fenced
 * code blocks and frontmatter; code files list class/function
 * declarations indented by nesting. Other extensions return empty.
 */
fun parseOutline(content: String, extension: String): List<OutlineEntry> {
    val ext = extension.lowercase()
    val isMarkdown = ext == "md" || ext == "markdown"
    val isCode = ext in CODE_EXTENSIONS
    if (!isMarkdown && !isCode) return emptyList()

    val entries = mutableListOf<OutlineEntry>()
    var pos = 0
    if (isMarkdown) {
        parseFrontmatter(content)?.let { pos = it.bodyStart }
    }
    var inFence = false
    while (pos < content.length) {
        val lineEnd = content.indexOf('\n', pos).let { if (it < 0) content.length else it }
        val line = content.substring(pos, lineEnd).trimEnd('\r')
        if (isMarkdown) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
            } else if (!inFence) {
                ATX_HEADING.find(line)?.let { match ->
                    entries.add(
                        OutlineEntry(
                            level = match.groupValues[1].length,
                            title = match.groupValues[2].trim(),
                            offset = pos,
                        )
                    )
                }
            }
        } else {
            CODE_DECLARATION.find(line)?.let { match ->
                val indent = match.groupValues[1].replace("\t", "    ").length
                entries.add(
                    OutlineEntry(
                        level = 1 + indent / 4,
                        title = "${match.groupValues[2]} ${match.groupValues[3]}",
                        offset = pos,
                    )
                )
            }
        }
        if (lineEnd >= content.length) break
        pos = lineEnd + 1
    }
    return entries
}

private val CODE_EXTENSIONS = setOf(
    "py", "js", "ts", "jsx", "tsx", "java", "kt", "kts", "go", "rs", "sh",
    "bash", "c", "h", "cpp", "hpp", "cs", "php", "rb", "swift", "lua",
    "pl", "scala", "groovy", "dart",
)

/**
 * Every non-overlapping occurrence of [query] in [content], capped at
 * [maxMatches] so a one-letter query in a huge note cannot allocate an
 * unbounded list.
 */
fun findMatches(
    content: String,
    query: String,
    caseSensitive: Boolean = false,
    maxMatches: Int = 10_000,
): List<IntRange> {
    if (query.isEmpty() || content.isEmpty()) return emptyList()
    val matches = mutableListOf<IntRange>()
    var from = 0
    while (from <= content.length - query.length && matches.size < maxMatches) {
        val index = content.indexOf(query, from, ignoreCase = !caseSensitive)
        if (index < 0) break
        matches.add(index until index + query.length)
        from = index + query.length
    }
    return matches
}

/**
 * Ordinal of match [currentIndex] among the matches the markdown preview
 * actually highlights, or -1 when the current match itself is not
 * highlighted there.
 *
 * The find bar counts matches in the source text, but the preview
 * annotator only sees rendered TEXT nodes: matches inside frontmatter
 * (hidden), fenced code, inline code spans, link destinations and HTML
 * tags are counted by the bar yet never painted. Using the source
 * ordinal for the orange current match therefore painted the wrong
 * occurrence after any such match. Excluding matches that start in a
 * non-rendered range keeps the orange ordinal aligned with the painted
 * occurrences. Remaining limit: a query that itself contains markdown
 * syntax (e.g. `**git**`) matches source text spanning syntax the
 * renderer eats, so its preview occurrence can still be ambiguous.
 */
fun markdownPreviewFindOrdinal(
    content: String,
    matches: List<IntRange>,
    currentIndex: Int,
): Int {
    if (currentIndex !in matches.indices) return -1
    val hidden = markdownNonRenderedRanges(content)
    fun isHidden(match: IntRange) = hidden.any { match.first in it }
    if (isHidden(matches[currentIndex])) return -1
    return matches.take(currentIndex).count { !isHidden(it) }
}

/** Source ranges the markdown preview does not paint as TEXT nodes. */
private fun markdownNonRenderedRanges(content: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var pos = 0
    parseFrontmatter(content)?.let {
        if (it.bodyStart > 0) ranges.add(0 until it.bodyStart)
        pos = it.bodyStart
    }
    var inFence = false
    var fenceStart = -1
    while (pos < content.length) {
        val lineEnd = content.indexOf('\n', pos)
            .let { if (it < 0) content.length else it }
        val nextPos = minOf(lineEnd + 1, content.length)
        val line = content.substring(pos, lineEnd)
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            if (inFence) {
                ranges.add(fenceStart until nextPos)
                inFence = false
            } else {
                inFence = true
                fenceStart = pos
            }
        } else if (!inFence) {
            // inline code spans: rendered, but not as TEXT nodes
            var tick = line.indexOf('`')
            while (tick >= 0) {
                val close = line.indexOf('`', tick + 1)
                if (close < 0) break
                ranges.add(pos + tick until pos + close + 1)
                tick = line.indexOf('`', close + 1)
            }
            // link/image destinations: ](destination)
            var bracket = line.indexOf("](")
            while (bracket >= 0) {
                val close = line.indexOf(')', bracket + 2)
                if (close < 0) break
                ranges.add(pos + bracket + 2 until pos + close)
                bracket = line.indexOf("](", close + 1)
            }
            // HTML tags
            var tag = line.indexOf('<')
            while (tag >= 0) {
                val close = line.indexOf('>', tag + 1)
                if (close < 0) break
                ranges.add(pos + tag until pos + close + 1)
                tag = line.indexOf('<', close + 1)
            }
        }
        if (lineEnd >= content.length) break
        pos = nextPos
    }
    if (inFence) ranges.add(fenceStart until content.length)
    return ranges
}

/** Replace every occurrence; returns the new text and the replace count. */
fun replaceAllMatches(
    content: String,
    query: String,
    replacement: String,
    caseSensitive: Boolean = false,
): Pair<String, Int> {
    val matches = findMatches(content, query, caseSensitive, maxMatches = Int.MAX_VALUE)
    if (matches.isEmpty()) return content to 0
    val builder = StringBuilder(content.length + matches.size * replacement.length)
    var pos = 0
    for (match in matches) {
        builder.append(content, pos, match.first)
        builder.append(replacement)
        pos = match.last + 1
    }
    builder.append(content, pos, content.length)
    return builder.toString() to matches.size
}

data class TextStats(
    val words: Int,
    val chars: Int,
    val lines: Int,
    val readingMinutes: Int,
)

/** Word/char/line counts in one pass. Words are whitespace-separated. */
fun textStats(content: String): TextStats {
    var words = 0
    var lines = if (content.isEmpty()) 0 else 1
    var inWord = false
    for (c in content) {
        if (c == '\n') lines++
        if (c.isWhitespace()) {
            inWord = false
        } else if (!inWord) {
            inWord = true
            words++
        }
    }
    return TextStats(
        words = words,
        chars = content.length,
        lines = lines,
        readingMinutes = if (words == 0) 0 else maxOf(1, (words + 199) / 200),
    )
}

/** Fraction (0..1) of [offset] inside a text of [length] chars. */
fun offsetFraction(offset: Int, length: Int): Float =
    if (length <= 0) 0f else (offset.toFloat() / length).coerceIn(0f, 1f)

/** Char offset for a fast-scroll [fraction] (0..1) of [length]. */
fun fractionOffset(fraction: Float, length: Int): Int =
    if (length <= 0) 0 else (fraction.coerceIn(0f, 1f) * length).toInt().coerceIn(0, length)
