package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/** Shared find-in-file highlight, reported by the find bar to every surface. */
class FindHighlightState {
    var matches: List<IntRange> by mutableStateOf(emptyList())
    var current: IntRange? by mutableStateOf(null)
    var currentIndex: Int by mutableIntStateOf(-1)
    var query: String by mutableStateOf("")
    var caseSensitive: Boolean by mutableStateOf(false)

    fun update(
        found: List<IntRange>,
        currentMatch: IntRange?,
        index: Int,
        query: String,
        caseSensitive: Boolean,
    ) {
        matches = found
        current = currentMatch
        currentIndex = index
        this.query = query
        this.caseSensitive = caseSensitive
    }

    fun clear() {
        matches = emptyList()
        current = null
        currentIndex = -1
        query = ""
    }
}

val FindMatchColor = Color(0x66FFEB3B)
val FindCurrentColor = Color(0xFFFF9800)

/** Background-span transformation for the Compose editor field. */
class FindHighlightTransformation(
    private val matches: List<IntRange>,
    private val current: IntRange?,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (matches.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val builder = AnnotatedString.Builder(text)
        for (match in matches) {
            val start = match.first.coerceIn(0, text.length)
            val end = (match.last + 1).coerceIn(start, text.length)
            if (end <= start) continue
            val isCurrent = match == current
            builder.addStyle(
                SpanStyle(
                    background = if (isCurrent) FindCurrentColor else FindMatchColor,
                    color = if (isCurrent) Color.Black else Color.Unspecified,
                ),
                start,
                end,
            )
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}
