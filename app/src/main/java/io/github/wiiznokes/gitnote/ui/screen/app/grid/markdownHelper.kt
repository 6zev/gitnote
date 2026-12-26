package io.github.wiiznokes.gitnote.ui.screen.app.grid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import com.mikepenz.markdown.compose.MarkdownSuccess
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.MarkdownAnimations
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.MarkdownColors
import com.mikepenz.markdown.model.MarkdownDimens
import com.mikepenz.markdown.model.MarkdownExtendedSpans
import com.mikepenz.markdown.model.MarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownPadding
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import com.mikepenz.markdown.model.ReferenceLinkHandler
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownExtendedSpans
import com.mikepenz.markdown.model.markdownInlineContent
import com.mikepenz.markdown.model.markdownPadding
import io.github.wiiznokes.gitnote.ui.component.FindCurrentColor
import io.github.wiiznokes.gitnote.ui.component.FindMatchColor
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser


@Composable
fun MarkdownCustom(
    content: String,
    onClick: () -> Unit,
) {
    // Everything below used to be allocated by the default parameters of
    // MarkdownCustomInner on every recomposition of every card: a new
    // parser/flavour/typography each time also defeated the markdown
    // library's own caching. Remember them per card instead.
    val uriHandler = remember(onClick) {
        object : UriHandler {
            override fun openUri(uri: String) {
                onClick()
            }
        }
    }
    val flavour = remember { GFMFlavourDescriptor() }
    val parser = remember(flavour) {
        MarkdownParser(flavour, cancellationToken = CancellationToken.NonCancellable)
    }
    // markdownTypographyScaled/markdownPadding/... are @Composable factory
    // functions of the library, so they cannot be built inside remember {};
    // they only allocate small value objects. The expensive/stateful pieces
    // (parser, flavour, components) are remembered above/below.
    val markdownTypography = markdownTypographyScaled(typography = MaterialTheme.typography)
    val components = remember {
        markdownComponents(checkbox = {
            MarkdownCheckBox(
                it.content,
                it.node,
                it.typography.text
            )
        })
    }
    val padding = markdownPadding()
    val dimens = markdownDimens()
    val imageTransformer = remember { NoOpImageTransformerImpl() }
    val annotator = markdownAnnotator()
    val extendedSpans = markdownExtendedSpans()
    val inlineContent = markdownInlineContent()
    val animations = markdownAnimations()
    val referenceLinkHandler = remember { ReferenceLinkHandlerImpl() }

    CompositionLocalProvider(
        LocalUriHandler provides uriHandler
    ) {
        MarkdownCustomInner(
            content = content,
            typography = markdownTypography,
            // no disabled verticalScroll wrapper: every card carried a
            // scrollable modifier (and its nested-scroll plumbing) that
            // could never scroll, and the card already clips at 500.dp
            modifier = Modifier,
            padding = padding,
            dimens = dimens,
            flavour = flavour,
            parser = parser,
            imageTransformer = imageTransformer,
            annotator = annotator,
            extendedSpans = extendedSpans,
            inlineContent = inlineContent,
            components = components,
            animations = animations,
            referenceLinkHandler = referenceLinkHandler,
        )
    }
}

@Composable
fun MarkdownCustomInner(
    content: String,
    colors: MarkdownColors = markdownColor(),
    typography: MarkdownTypography,
    modifier: Modifier = Modifier.fillMaxSize(),
    padding: MarkdownPadding = markdownPadding(),
    dimens: MarkdownDimens = markdownDimens(),
    flavour: MarkdownFlavourDescriptor = GFMFlavourDescriptor(),
    parser: MarkdownParser = MarkdownParser(flavour, cancellationToken = CancellationToken.NonCancellable),
    imageTransformer: ImageTransformer = NoOpImageTransformerImpl(),
    annotator: MarkdownAnnotator = markdownAnnotator(),
    extendedSpans: MarkdownExtendedSpans = markdownExtendedSpans(),
    inlineContent: MarkdownInlineContent = markdownInlineContent(),
    components: MarkdownComponents = markdownComponents(checkbox = {
        MarkdownCheckBox(
            it.content,
            it.node,
            it.typography.text
        )
    }),
    animations: MarkdownAnimations = markdownAnimations(),
    referenceLinkHandler: ReferenceLinkHandler = ReferenceLinkHandlerImpl(),
    lookupLinks: Boolean = true,
    loading: @Composable (modifier: Modifier) -> Unit = { Box(modifier) },
    success: @Composable (state: State.Success, components: MarkdownComponents, modifier: Modifier) -> Unit = { state, components, modifier ->
        MarkdownSuccess(state = state, components = components, modifier = modifier)
    },
    error: @Composable (modifier: Modifier) -> Unit = { Box(modifier) },
) = com.mikepenz.markdown.compose.Markdown(
    content = content,
    colors = colors,
    typography = typography,
    modifier = modifier,
    padding = padding,
    dimens = dimens,
    flavour = flavour,
    parser = parser,
    imageTransformer = imageTransformer,
    annotator = annotator,
    extendedSpans = extendedSpans,
    inlineContent = inlineContent,
    components = components,
    animations = animations,
    referenceLinkHandler = referenceLinkHandler,
    lookupLinks = lookupLinks,
    loading = loading,
    success = success,
    error = error,
)


private fun TextStyle.scaled(scale: Float): TextStyle = copy(
    fontSize = fontSize.scale(scale),
    lineHeight = lineHeight.scale(scale),
    letterSpacing = letterSpacing.scale(scale)
)

private fun TextUnit.scale(scale: Float): TextUnit =
    if (this.isSpecified) this * scale else this

@Composable
fun markdownTypographyScaled(
    typography: Typography,
    scale: Float = 0.85f
): MarkdownTypography = markdownTypography(
    h1 = typography.headlineLarge,
    h2 = typography.headlineMedium,
    h3 = typography.headlineSmall,
    h4 = typography.titleLarge,
    h5 = typography.titleMedium,
    h6 = typography.titleSmall,
    text = typography.bodyLarge.scaled(scale),
    code = typography.bodyMedium
        .scaled(scale)
        .copy(fontFamily = FontFamily.Monospace),
    inlineCode = typography.bodyLarge
        .scaled(scale)
        .copy(fontFamily = FontFamily.Monospace),
    quote = typography.bodyMedium
        .scaled(scale)
        .plus(SpanStyle(fontStyle = FontStyle.Italic)),
    paragraph = typography.bodyLarge.scaled(scale),
    ordered = typography.bodyLarge.scaled(scale),
    bullet = typography.bodyLarge.scaled(scale),
    list = typography.bodyLarge.scaled(scale),
    table = typography.bodyLarge.scaled(scale),
    textLink = TextLinkStyles(
        style = typography.bodyLarge
            .scaled(scale)
            .copy(
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline
            )
            .toSpanStyle()
    )
)
/**
 * Locked-note preview renderer. Same remembered parser/flavour/components
 * as the grid cards: the mikepenz `Markdown` defaults allocate a fresh
 * parser and typography on every recomposition and defeat its own cache,
 * which is exactly what a long locked note cannot afford.
 */
@Composable
fun MarkdownPreview(
    content: String,
    imageTransformer: ImageTransformer,
    findQuery: String = "",
    findCaseSensitive: Boolean = false,
    findCurrentIndex: Int = -1,
) {
    val flavour = remember { GFMFlavourDescriptor() }
    val parser = remember(flavour) {
        MarkdownParser(flavour, cancellationToken = CancellationToken.NonCancellable)
    }
    val components = remember {
        markdownComponents(checkbox = {
            MarkdownCheckBox(
                it.content,
                it.node,
                it.typography.text
            )
        })
    }
    val referenceLinkHandler = remember { ReferenceLinkHandlerImpl() }
    // Find highlight: the annotator sees each rendered TEXT node, so
    // occurrences are found in the text the reader actually sees
    // (markdown syntax the renderer eats never shifts the highlight).
    // The current match ordinal counts only painted occurrences (see
    // markdownPreviewFindOrdinal): source matches in frontmatter,
    // fences, code spans and link destinations never reach a TEXT
    // node and must not shift the orange match.
    // A query containing markdown syntax (`**git**`, `## head`) never
    // appears verbatim in a rendered TEXT node; search the preview for
    // the visible text inside the syntax so it still highlights.
    val previewQuery = findQuery.trim()
        .trim('*', '_', '~', '`', '#', '>', '[', ']')
        .trim()
        .ifEmpty { findQuery }
    val annotator = remember(previewQuery, findCaseSensitive, findCurrentIndex, content) {
        if (previewQuery.isEmpty()) {
            markdownAnnotator()
        } else {
            var occurrence = -1
            markdownAnnotator { nodeContent, child ->
                if (child.type != MarkdownTokenTypes.TEXT) {
                    false
                } else {
                    val nodeText = child.getTextInNode(nodeContent).toString()
                    var from = 0
                    var appended = 0
                    while (true) {
                        val at = nodeText.indexOf(
                            previewQuery, from, ignoreCase = !findCaseSensitive
                        )
                        if (at < 0) break
                        occurrence++
                        append(nodeText.substring(appended, at))
                        val isCurrent = occurrence == findCurrentIndex
                        pushStyle(
                            SpanStyle(
                                background = if (isCurrent) {
                                    FindCurrentColor
                                } else {
                                    FindMatchColor
                                },
                                color = if (isCurrent) {
                                    androidx.compose.ui.graphics.Color.Black
                                } else {
                                    androidx.compose.ui.graphics.Color.Unspecified
                                },
                            )
                        )
                        append(nodeText.substring(at, at + previewQuery.length))
                        pop()
                        appended = at + previewQuery.length
                        from = appended
                    }
                    append(nodeText.substring(appended))
                    true
                }
            }
        }
    }
    MarkdownCustomInner(
        content = content,
        typography = markdownTypography(),
        modifier = Modifier,
        flavour = flavour,
        parser = parser,
        imageTransformer = imageTransformer,
        components = components,
        annotator = annotator,
        referenceLinkHandler = referenceLinkHandler,
    )
}
