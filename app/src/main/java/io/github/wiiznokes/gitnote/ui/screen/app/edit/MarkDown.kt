package io.github.wiiznokes.gitnote.ui.screen.app.edit

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.manager.FILE_LINK_SCHEME
import io.github.wiiznokes.gitnote.manager.NOTE_LINK_SCHEME
import io.github.wiiznokes.gitnote.manager.TAG_LINK_SCHEME
import io.github.wiiznokes.gitnote.manager.WikiResolution
import io.github.wiiznokes.gitnote.manager.decodeLinkPayload
import io.github.wiiznokes.gitnote.manager.parseTags
import io.github.wiiznokes.gitnote.manager.parseWikiLinks
import io.github.wiiznokes.gitnote.manager.preprocessForPreview
import io.github.wiiznokes.gitnote.ui.component.FullScreenImage
import io.github.wiiznokes.gitnote.ui.component.LocalImageTransformer
import io.github.wiiznokes.gitnote.ui.component.openAttachmentExternal
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.MarkDownVM
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

/**
 * Editor body: the text field, or the read-only markdown preview.
 *
 * The preview copy is preprocessed (wikilinks/tags/attachments become
 * `gitnote-*://` links, frontmatter hidden, local images rendered from the
 * repository) while the stored file keeps the portable syntax.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkDownContent(
    vm: MarkDownVM,
    textFocusRequester: FocusRequester,
    onFinished: () -> Unit,
    isReadOnlyModeActive: Boolean,
    textContent: State<TextFieldValue>,
    backlinks: List<Note> = emptyList(),
    onOpenNoteTarget: (String) -> Unit = {},
    onOpenBacklink: (Note) -> Unit = {},
    onOpenTag: (String) -> Unit = {},
) {
    if (!isReadOnlyModeActive) {
        GenericTextField(
            vm = vm,
            textFocusRequester = textFocusRequester,
            onFinished = onFinished,
            textContent = textContent
        )
        return
    }

    val context = LocalContext.current
    val notePath = vm.previousNote.relativePath
    val repoPath = remember { vm.prefs.repoPathBlocking() }
    val assetsFolder by vm.prefs.assetsFolder.getAsState()
    val text = textContent.value.text

    // Which wikilinks have no note yet (marked in the preview). No debounce:
    // the text cannot change while locked, and resolving late would swap the
    // preview content under a selection the user just started by long
    // pressing to copy.
    val unresolvedTargets by produceState<Set<String>>(
        initialValue = emptySet(),
        text,
        notePath,
    ) {
        val targets = parseWikiLinks(text)
            .filter { !it.embed }
            .map { it.target }
            .distinct()
        value = withContext(Dispatchers.IO) {
            val storage = MyApp.appModule.storageManager
            targets.filter { target ->
                storage.resolveWikiLink(target, notePath) is WikiResolution.Unresolved
            }.toSet()
        }
    }

    val previewContent = remember(text, notePath, unresolvedTargets) {
        preprocessForPreview(text, notePath, unresolvedTargets)
    }
    val noteTags = remember(text) { parseTags(text).sorted() }

    var fullScreenImage by remember { mutableStateOf<File?>(null) }
    val imageTransformer = remember(repoPath, notePath, assetsFolder) {
        LocalImageTransformer(
            repoPath = repoPath,
            notePath = notePath,
            assetsFolder = assetsFolder,
            onImageClick = { fullScreenImage = it },
        )
    }

    val defaultUriHandler = LocalUriHandler.current
    val uriHandler = remember(
        onOpenNoteTarget,
        onOpenTag,
        repoPath,
        context,
        defaultUriHandler,
    ) {
        object : UriHandler {
            override fun openUri(uri: String) {
                when {
                    uri.startsWith("$NOTE_LINK_SCHEME://") ->
                        onOpenNoteTarget(
                            decodeLinkPayload(uri.removePrefix("$NOTE_LINK_SCHEME://"))
                        )
                    uri.startsWith("$TAG_LINK_SCHEME://") ->
                        onOpenTag(uri.removePrefix("$TAG_LINK_SCHEME://"))
                    uri.startsWith("$FILE_LINK_SCHEME://") ->
                        openAttachmentExternal(
                            context,
                            repoPath,
                            decodeLinkPayload(uri.removePrefix("$FILE_LINK_SCHEME://")),
                        )
                    else -> defaultUriHandler.openUri(uri)
                }
            }
        }
    }

    // Keep the preview scroll across lock/unlock, and start the first
    // locked view near the caret instead of at the top of a long note.
    val scrollState = rememberSaveable(notePath, saver = ScrollState.Saver) {
        ScrollState(0)
    }
    var positioned by rememberSaveable(notePath) { mutableStateOf(false) }
    LaunchedEffect(notePath) {
        if (!positioned) {
            val fraction = if (text.isEmpty()) {
                0f
            } else {
                vm.selection.value.start.toFloat() / text.length
            }
            if (fraction > 0f) {
                snapshotFlow { scrollState.maxValue }
                    .first { it != Int.MAX_VALUE && it > 0 }
                scrollState.scrollTo((scrollState.maxValue * fraction).roundToInt())
            }
            positioned = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            if (noteTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    noteTags.forEach { tag ->
                        AssistChip(
                            onClick = { onOpenTag(tag) },
                            label = { Text("#$tag") },
                        )
                    }
                }
            }

            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                SelectionContainer {
                    Markdown(
                        content = previewContent,
                        imageTransformer = imageTransformer,
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))
            Text(
                text = stringResource(R.string.backlinks),
                style = MaterialTheme.typography.titleMedium,
            )
            if (backlinks.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_backlinks),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            } else {
                backlinks.forEach { source ->
                    TextButton(
                        onClick = { onOpenBacklink(source) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = source.relativePath,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    fullScreenImage?.let { file ->
        FullScreenImage(file = file, onDismiss = { fullScreenImage = null })
    }
}


@Composable
fun TextFormatRow(
    vm: MarkDownVM,
    modifier: Modifier = Modifier,
    textFormatExpanded: MutableState<Boolean>
) {

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(bottomBarHeight)
            .scrollable(rememberScrollState(initial = 0), orientation = Orientation.Horizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        SmallButton(
            onClick = { vm.onTitle() },
            imageVector = Icons.Default.Title,
            contentDescription = "title"
        )

        SmallButton(
            onClick = { vm.onBold() },
            imageVector = Icons.Default.FormatBold,
            contentDescription = "bold"
        )
        SmallButton(
            onClick = { vm.onItalic() },
            imageVector = Icons.Default.FormatItalic,
            contentDescription = "italic"
        )

        SmallSeparator()

        SmallButton(
            onClick = { vm.onLink() },
            imageVector = Icons.Default.Link,
            contentDescription = "link"
        )

        SmallButton(
            onClick = { vm.onCode() },
            imageVector = Icons.Default.Code,
            contentDescription = "code"
        )
        SmallButton(
            onClick = { vm.onQuote() },
            imageVector = Icons.Default.FormatQuote,
            contentDescription = "quote"
        )

        SmallSeparator()

        SmallButton(
            onClick = { vm.onUnorderedList() },
            imageVector = Icons.AutoMirrored.Filled.List,
            contentDescription = "unordered list"
        )
        SmallButton(
            onClick = { vm.onNumberedList() },
            imageVector = Icons.Default.FormatListNumbered,
            contentDescription = "list number"
        )
        SmallButton(
            onClick = { vm.onTaskList() },
            imageVector = Icons.Default.Checklist,
            contentDescription = "checklist"
        )


        SmallSeparator()

        SmallButton(
            onClick = {
                textFormatExpanded.value = false
            },
            imageVector = Icons.Default.Close,
            contentDescription = "close"
        )
    }
}
