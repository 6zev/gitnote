package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import io.github.wiiznokes.gitnote.manager.CodeTokenType
import io.github.wiiznokes.gitnote.manager.hasCodeHighlight
import io.github.wiiznokes.gitnote.manager.highlightCode

/**
 * MT Manager-style code colours. The dark palette matches the reference
 * screenshots (orange keywords, green strings, blue numbers, purple
 * builtins on a near-black background); the light palette is the same hues
 * darkened enough to read on white.
 */
private class CodePalette(
    val keyword: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val function: Color,
    val builtin: Color,
    val typeColor: Color,
    val constant: Color,
    val annotation: Color,
    val key: Color,
    val added: Color,
    val removed: Color,
) {
    fun styleFor(type: CodeTokenType): SpanStyle = when (type) {
        CodeTokenType.KEYWORD -> SpanStyle(color = keyword)
        CodeTokenType.STRING -> SpanStyle(color = string)
        CodeTokenType.NUMBER -> SpanStyle(color = number)
        CodeTokenType.COMMENT -> SpanStyle(color = comment, fontStyle = FontStyle.Italic)
        CodeTokenType.FUNCTION -> SpanStyle(color = function)
        CodeTokenType.BUILTIN -> SpanStyle(color = builtin)
        CodeTokenType.TYPE -> SpanStyle(color = typeColor)
        CodeTokenType.CONSTANT -> SpanStyle(color = constant)
        CodeTokenType.ANNOTATION -> SpanStyle(color = annotation)
        CodeTokenType.KEY -> SpanStyle(color = key)
        CodeTokenType.ADDED -> SpanStyle(color = added)
        CodeTokenType.REMOVED -> SpanStyle(color = removed)
    }
}

private val DARK_PALETTE = CodePalette(
    keyword = Color(0xFFE67E22),
    string = Color(0xFF7CB342),
    number = Color(0xFF42A5F5),
    comment = Color(0xFF757575),
    function = Color(0xFFE8A33D),
    builtin = Color(0xFF9575CD),
    typeColor = Color(0xFFCE93D8),
    constant = Color(0xFFE67E22),
    annotation = Color(0xFFFFCA28),
    key = Color(0xFFFFB74D),
    added = Color(0xFF7CB342),
    removed = Color(0xFFEF5350),
)

/** Colour for a token type, shared with the native locked code viewer. */
fun codeTokenColor(type: CodeTokenType, dark: Boolean): Color {
    val palette = if (dark) DARK_PALETTE else LIGHT_PALETTE
    return palette.styleFor(type).color
}

private val LIGHT_PALETTE = CodePalette(
    keyword = Color(0xFFD35400),
    string = Color(0xFF2E7D32),
    number = Color(0xFF1565C0),
    comment = Color(0xFF757575),
    function = Color(0xFFB26A00),
    builtin = Color(0xFF5E35B1),
    typeColor = Color(0xFFAD1457),
    constant = Color(0xFFD35400),
    annotation = Color(0xFFF9A825),
    key = Color(0xFF6A1B9A),
    added = Color(0xFF2E7D32),
    removed = Color(0xFFC62828),
)

/**
 * Colours code text without changing it, so offset mapping is identity and
 * caret/selection behaviour is untouched. The last result is cached by
 * text identity: the field calls [filter] on every recomposition, but the
 * scan only reruns when the text actually changed.
 */
private class CodeHighlightTransformation(
    private val extension: String,
    private val palette: CodePalette,
) : VisualTransformation {
    private var cachedText: String? = null
    private var cachedResult: AnnotatedString? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val plain = text.text
        val cached = cachedResult
        // identity first: String.equals over a whole file on every frame
        // of a scroll is exactly the kind of cost this cache exists to avoid
        if (cached != null && (plain === cachedText || plain == cachedText)) {
            return TransformedText(cached, OffsetMapping.Identity)
        }
        val spans = highlightCode(plain, extension)
        val result = AnnotatedString(
            text = plain,
            spanStyles = spans.map { span ->
                AnnotatedString.Range(
                    palette.styleFor(span.type),
                    span.start,
                    span.end,
                )
            },
        )
        cachedText = plain
        cachedResult = result
        return TransformedText(result, OffsetMapping.Identity)
    }
}

/**
 * Highlight transformation for [extension], or null for plain-text files.
 * Palette follows the current theme background, so it flips with dark mode.
 */
@Composable
fun rememberCodeHighlightTransformation(extension: String): VisualTransformation? {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(extension, dark) {
        if (hasCodeHighlight(extension)) {
            CodeHighlightTransformation(
                extension = extension,
                palette = if (dark) DARK_PALETTE else LIGHT_PALETTE,
            )
        } else {
            null
        }
    }
}

/**
 * Highlighted preview text for note cards in the grid/list, or null for
 * plain-text files. Card previews are short (capped), so the scan runs
 * synchronously and is remembered per preview text: scrolling the list
 * does not rescan cards that stay composed.
 */
@Composable
fun rememberHighlightedPreview(text: String, extension: String): AnnotatedString? {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(text, extension, dark) {
        if (!hasCodeHighlight(extension)) {
            null
        } else {
            val palette = if (dark) DARK_PALETTE else LIGHT_PALETTE
            val spans = highlightCode(text, extension)
            if (spans.isEmpty()) {
                null
            } else {
                AnnotatedString(
                    text = text,
                    spanStyles = spans.map { span ->
                        AnnotatedString.Range(
                            palette.styleFor(span.type),
                            span.start,
                            span.end,
                        )
                    },
                )
            }
        }
    }
}
