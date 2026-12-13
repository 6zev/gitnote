package io.github.wiiznokes.gitnote.ui.model

/**
 * How much of a note the grid card actually renders when its height is
 * capped (500.dp, see NoteCard). A card shows roughly a thousand characters
 * before the rest is clipped, so feeding the whole note (indexed notes can
 * be up to 2 MB) to the markdown parser and the text layout is pure waste
 * while scrolling. 2000 chars keeps a comfortable margin above what can be
 * visible.
 */
const val NOTE_PREVIEW_MAX_CHARS = 2000

/**
 * The content a grid card should render. When the user asked for the full
 * note height the whole content is returned untouched; otherwise the
 * preview is truncated, preferably at a line break so markdown constructs
 * (lists, headings, code fences) are not cut in the middle of a line.
 *
 * This only affects the preview: the [io.github.wiiznokes.gitnote.data.room.Note]
 * itself keeps its full content, which the editor relies on.
 */
fun notePreviewContent(
    content: String,
    showFullNoteHeight: Boolean,
    maxChars: Int = NOTE_PREVIEW_MAX_CHARS,
): String {
    if (showFullNoteHeight || content.length <= maxChars) {
        return content
    }

    val truncated = content.take(maxChars)
    val lastLineBreak = truncated.lastIndexOf('\n')

    // Only cut at a line break if it does not throw away most of the
    // preview (e.g. one very long first line).
    return if (lastLineBreak > maxChars / 2) {
        truncated.substring(0, lastLineBreak)
    } else {
        truncated
    }
}
