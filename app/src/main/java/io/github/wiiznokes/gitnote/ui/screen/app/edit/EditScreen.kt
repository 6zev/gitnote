package io.github.wiiznokes.gitnote.ui.screen.app.edit

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.TextFormat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.manager.AttachmentImporter
import io.github.wiiznokes.gitnote.manager.AttachmentSource
import io.github.wiiznokes.gitnote.manager.ExtensionType
import io.github.wiiznokes.gitnote.manager.LARGE_ATTACHMENT_BYTES
import io.github.wiiznokes.gitnote.manager.MergeConflictPendingException
import io.github.wiiznokes.gitnote.manager.WikiResolution
import io.github.wiiznokes.gitnote.manager.attachmentMarkdown
import io.github.wiiznokes.gitnote.manager.noteNameKey
import io.github.wiiznokes.gitnote.manager.wikiQueryAtCursor
import io.github.wiiznokes.gitnote.manager.extensionType
import io.github.wiiznokes.gitnote.ui.component.RequestConfirmationDialog
import io.github.wiiznokes.gitnote.ui.component.SimpleIcon
import io.github.wiiznokes.gitnote.ui.destination.EditParams
import io.github.wiiznokes.gitnote.ui.model.EditType
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.MarkDownVM
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.TextVM
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.newEditViewModel
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.newMarkDownVM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private const val TAG = "EditScreen"


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(
    editParams: EditParams,
    onFinished: () -> Unit,
    onOpenHistory: (String) -> Unit,
    onOpenNote: (Note) -> Unit = {},
    onOpenTag: (String) -> Unit = {},
) {


    val extension = editParams.fileExtension()

    val vm = when (extensionType(extension.text)) {
        ExtensionType.Text -> newEditViewModel(editParams)
        ExtensionType.Markdown -> newMarkDownVM(editParams)
        null -> throw Exception("file extension not supported, but present in the database?? $extension")
    }

    val showShouldQuitDialog = rememberSaveable {
        mutableStateOf(false)
    }

    RequestConfirmationDialog(
        expanded = showShouldQuitDialog,
        text = stringResource(R.string.confirmation_quit_edit_dialog),
        onConfirmation = {
            vm.shouldSaveWhenQuitting = false
            onFinished()
        }
    )

    BackHandler {
        if (vm.isPreviousNoteTheSame()) {
            vm.shouldSaveWhenQuitting = false
            onFinished()
        } else {
            showShouldQuitDialog.value = true
        }
    }

    val nameFocusRequester = remember { FocusRequester() }
    val textFocusRequester = remember { FocusRequester() }

    // tricks to request focus only one time
    var lastId: Boolean by rememberSaveable { mutableStateOf(false) }
    if (!lastId) {
        lastId = true
        LaunchedEffect(null) {
            if (vm.editType == EditType.Create) {
                nameFocusRequester.requestFocus()
            }
        }
    }

    val isReadOnlyModeActive =
        !vm.shouldForceNotReadOnlyMode.value && vm.prefs.isReadOnlyModeActive.getAsState().value

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageManager = MyApp.appModule.storageManager
    val uiHelper = MyApp.appModule.uiHelper

    // backlinks of the saved version, refreshed when entering the preview
    val backlinks by produceState<List<Note>>(
        initialValue = emptyList(),
        vm.previousNote.relativePath,
        isReadOnlyModeActive,
    ) {
        value = withContext(Dispatchers.IO) {
            storageManager.backlinks(vm.previousNote.relativePath)
        }
    }

    var unresolvedTarget by remember { mutableStateOf<String?>(null) }
    var ambiguousCandidates by remember { mutableStateOf<List<String>>(emptyList()) }

    fun openResolvedNote(note: Note) {
        if (note.relativePath == vm.previousNote.relativePath) return
        // flush the current edit first: the editor below in the stack must
        // not overwrite the note we are leaving
        if (!vm.isPreviousNoteTheSame()) vm.save()
        onOpenNote(note)
    }

    fun onOpenNoteTarget(target: String) {
        scope.launch {
            val resolution = withContext(Dispatchers.IO) {
                storageManager.resolveWikiLink(target, vm.previousNote.relativePath)
            }
            when (resolution) {
                is WikiResolution.Resolved -> {
                    val note = withContext(Dispatchers.IO) {
                        storageManager.getNote(resolution.relativePath)
                    }
                    if (note != null) openResolvedNote(note)
                }
                is WikiResolution.Ambiguous ->
                    ambiguousCandidates = resolution.candidates
                WikiResolution.Unresolved -> unresolvedTarget = target
            }
        }
    }

    // --- attachments -----------------------------------------------------
    var pendingAttachSources by remember {
        mutableStateOf<List<AttachmentSource>>(emptyList())
    }

    fun storeAndInsert(sources: List<AttachmentSource>) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                storageManager.addAttachments(sources)
            }
            result.onSuccess { stored ->
                val folder = vm.previousNote.parentFolderPath()
                val snippets = stored.joinToString("\n\n") { attachment ->
                    attachmentMarkdown(folder, attachment)
                }
                vm.insertAtCursor("\n\n$snippets\n")
                uiHelper.makeToast(uiHelper.getString(R.string.attachment_added))
            }.onFailure { err ->
                uiHelper.makeToast(
                    if (err is MergeConflictPendingException) {
                        uiHelper.getString(R.string.capture_pending_conflict)
                    } else {
                        uiHelper.getString(
                            R.string.attachment_failed,
                            err.message ?: "",
                        )
                    }
                )
            }
            sources.forEach { it.file.delete() }
        }
    }

    fun importAndAttach(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val (sources, skipped) = withContext(Dispatchers.IO) {
                AttachmentImporter.importForEditor(context, uris)
            }
            if (skipped.isNotEmpty()) {
                uiHelper.makeToast(
                    uiHelper.getString(
                        R.string.attachment_skipped,
                        skipped.joinToString(", "),
                    )
                )
            }
            if (sources.isEmpty()) return@launch
            if (sources.sumOf { it.sizeBytes } > LARGE_ATTACHMENT_BYTES) {
                pendingAttachSources = sources
            } else {
                storeAndInsert(sources)
            }
        }
    }

    val attachLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> importAndAttach(uris) }

    fun onAttachClick() {
        attachLauncher.launch(arrayOf("*/*"))
    }

    fun onPasteImageClick() {
        val uri = AttachmentImporter.clipboardImageUri(context)
        if (uri == null) {
            uiHelper.makeToast(uiHelper.getString(R.string.share_unsupported))
        } else {
            importAndAttach(listOf(uri))
        }
    }

    unresolvedTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { unresolvedTarget = null },
            title = { Text(stringResource(R.string.create_linked_note_title)) },
            text = {
                Text(stringResource(R.string.create_linked_note_message, target))
            },
            confirmButton = {
                TextButton(onClick = {
                    unresolvedTarget = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            storageManager.createNoteFromWikiTarget(
                                target,
                                vm.previousNote.relativePath,
                            )
                        }
                        result.onSuccess { note -> openResolvedNote(note) }
                            .onFailure { err ->
                                uiHelper.makeToast(
                                    if (err is MergeConflictPendingException) {
                                        uiHelper.getString(
                                            R.string.capture_pending_conflict
                                        )
                                    } else {
                                        uiHelper.getString(
                                            R.string.capture_failed,
                                            err.message ?: "",
                                        )
                                    }
                                )
                            }
                    }
                }) {
                    Text(stringResource(R.string.create))
                }
            },
            dismissButton = {
                TextButton(onClick = { unresolvedTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (ambiguousCandidates.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { ambiguousCandidates = emptyList() },
            title = { Text(stringResource(R.string.which_note)) },
            text = {
                Column {
                    ambiguousCandidates.forEach { path ->
                        TextButton(onClick = {
                            ambiguousCandidates = emptyList()
                            scope.launch {
                                val note = withContext(Dispatchers.IO) {
                                    storageManager.getNote(path)
                                }
                                if (note != null) openResolvedNote(note)
                            }
                        }) {
                            Text(path)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { ambiguousCandidates = emptyList() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (pendingAttachSources.isNotEmpty()) {
        val totalMb = pendingAttachSources.sumOf { it.sizeBytes } / (1024 * 1024)
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.large_attachment_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.large_attachment_message,
                        pendingAttachSources.size,
                        totalMb,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val sources = pendingAttachSources
                    pendingAttachSources = emptyList()
                    storeAndInsert(sources)
                }) {
                    Text(stringResource(R.string.add_anyway))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingAttachSources.forEach { it.file.delete() }
                    pendingAttachSources = emptyList()
                }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            val backgroundColor = MaterialTheme.colorScheme.surfaceColorAtElevation(15.dp)

            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = backgroundColor
                ),
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (vm.isPreviousNoteTheSame()) {
                                vm.shouldSaveWhenQuitting = false
                                onFinished()
                            } else {
                                showShouldQuitDialog.value = true
                            }
                        },
                    ) {
                        SimpleIcon(
                            imageVector = Icons.AutoMirrored.Default.ArrowBack,
                        )
                    }
                },
                title = {

                    TextField(
                        textStyle = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(nameFocusRequester),
                        // `name.extension`: the extension is edited here, and the
                        // file is renamed on save
                        value = vm.title.value,
                        onValueChange = {
                            vm.onTitleChange(it)
                        },
                        readOnly = isReadOnlyModeActive,
                        singleLine = true,
                        placeholder = {
                            Text(text = stringResource(R.string.note_name))
                        },
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = MaterialTheme.colorScheme.tertiary,
                            unfocusedTextColor = MaterialTheme.colorScheme.tertiary,
                            focusedContainerColor = backgroundColor,
                            unfocusedContainerColor = backgroundColor,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                textFocusRequester.requestFocus()
                            }
                        )
                    )
                },
                actions = {
                    IconButton(
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        onClick = {
                            vm.setReadOnlyMode(!isReadOnlyModeActive)
                        },
                    ) {
                        SimpleIcon(
                            imageVector = if (isReadOnlyModeActive) {
                                Icons.Default.Lock
                            } else {
                                Icons.Default.LockOpen
                            },
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            // bug: https://issuetracker.google.com/issues/224005027
            //AnimatedVisibility(visible = currentNoteFolderRelativePath.isNotEmpty()) {
            // The save/done button stays while the note is locked: locking
            // is how the user reads and copies without editing by accident,
            // and edits made before locking still need a way to be saved
            // (with no edits it simply leaves the note).
            if (vm.name.value.text.isNotEmpty()) {
                FloatingActionButton(
                    modifier = Modifier
                        .padding(bottom = bottomBarHeight),
                    containerColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(20.dp),
                    onClick = {
                        vm.save(onSuccess = onFinished)
                    }
                ) {
                    SimpleIcon(
                        imageVector = Icons.Default.Done,
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    ) { paddingValues ->

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {

            Box(
                modifier = Modifier.weight(1f)
            ) {
                // pass the State down and only read it in the leaf: reading
                // vm.content here recomposed the whole column (bottom bar
                // included) on every keystroke
                when (vm) {
                    is MarkDownVM -> {
                        MarkDownContent(
                            vm = vm,
                            textFocusRequester = textFocusRequester,
                            onFinished = onFinished,
                            isReadOnlyModeActive = isReadOnlyModeActive,
                            textContent = vm.content,
                            backlinks = backlinks,
                            onOpenNoteTarget = ::onOpenNoteTarget,
                            onOpenBacklink = { note -> openResolvedNote(note) },
                            onOpenTag = { tag ->
                                if (!vm.isPreviousNoteTheSame()) vm.save()
                                onOpenTag(tag)
                            },
                        )
                    }

                    else -> {
                        GenericTextField(
                            vm = vm,
                            textFocusRequester = textFocusRequester,
                            onFinished = onFinished,
                            isReadOnlyModeActive = isReadOnlyModeActive,
                            textContent = vm.content
                        )
                    }
                }
            }

            if (vm is MarkDownVM && !isReadOnlyModeActive) {
                WikiLinkAutocomplete(vm = vm)
            }

            when (vm) {
                is MarkDownVM -> {
                    val textFormatExpanded =
                        rememberSaveable(isReadOnlyModeActive) { mutableStateOf(false) }

                    if (textFormatExpanded.value) {
                        TextFormatRow(vm = vm, textFormatExpanded = textFormatExpanded)
                    } else {
                        DefaultRow(
                            vm = vm,
                            isReadOnlyModeActive = isReadOnlyModeActive,
                            onOpenHistory = onOpenHistory,
                            onAttachClick = ::onAttachClick,
                            onPasteImageClick = ::onPasteImageClick,
                            leftContent = {
                                SmallButton(
                                    onClick = {
                                        textFormatExpanded.value = true
                                    },
                                    enabled = !isReadOnlyModeActive,
                                    imageVector = Icons.Default.TextFormat,
                                    contentDescription = "text format"
                                )
                            }
                        )
                    }

                }

                else -> {
                    DefaultRow(
                        vm = vm,
                        isReadOnlyModeActive = isReadOnlyModeActive,
                        onOpenHistory = onOpenHistory,
                    )
                }
            }
        }


    }
}

@Composable
fun GenericTextField(
    vm: TextVM,
    textFocusRequester: FocusRequester,
    onFinished: () -> Unit,
    isReadOnlyModeActive: Boolean = false,
    textContent: State<TextFieldValue>,
) {
    // TextFieldDefaults.colors is a @Composable factory: it cannot be
    // built inside remember {}, and it only allocates a small value object
    val colorScheme = MaterialTheme.colorScheme
    val colors = TextFieldDefaults.colors(
        focusedContainerColor = colorScheme.background,
        unfocusedContainerColor = colorScheme.background,
        focusedTextColor = colorScheme.onBackground,
        unfocusedTextColor = colorScheme.onBackground,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )
    val typography = MaterialTheme.typography
    val isCode = remember(vm.previousNote.relativePath) {
        vm.previousNote.fileExtension().isCode()
    }
    // a monospace font makes source code and config files readable
    val codeTextStyle = remember(typography, isCode) {
        if (isCode) {
            typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
        } else {
            null
        }
    }
    val textStyle = codeTextStyle ?: LocalTextStyle.current
    val keyboardActions = remember(vm, onFinished) {
        KeyboardActions(
            onDone = { vm.save(onSuccess = onFinished) }
        )
    }

    TextField(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(textFocusRequester),
        value = textContent.value,
        onValueChange = { vm.onValueChange(it) },
        textStyle = textStyle,
        colors = colors,
        keyboardActions = keyboardActions,
        readOnly = isReadOnlyModeActive
    )


}
/**
 * `[[query` autocomplete: a small suggestion row above the bottom bar.
 * Reads the content state in this leaf only, so typing does not recompose
 * the whole editor screen. Suggestions come from the name index (bounded,
 * debounced), never from scanning the repository.
 */
@Composable
private fun WikiLinkAutocomplete(vm: MarkDownVM) {
    val content = vm.content.value
    // the live caret: content.selection only moves on text changes, so that
    // a long-press selection is never fed back into the field (see TextVM)
    val cursor = vm.selection.value.start
    val context = wikiQueryAtCursor(content.text, cursor)
        ?: return
    val (openOffset, query) = context

    val suggestions by produceState<List<Pair<String, String>>>(
        initialValue = emptyList(),
        query,
    ) {
        delay(150)
        value = withContext(Dispatchers.IO) {
            val dao = MyApp.appModule.repoDatabase.repoDatabaseDao
            val rows = dao.searchNotesByName(query.lowercase(), limit = 8)
            // insert the bare name when it is unique, the full path when
            // several notes share the name
            rows.map { row ->
                val name = row.fileName.substringBeforeLast(
                    '.',
                    missingDelimiterValue = row.fileName,
                )
                val sameName = dao.notePathsByNameLower(noteNameKey(name))
                val insert = if (sameName.size <= 1) {
                    name
                } else {
                    row.relativePath.substringBeforeLast(
                        '.',
                        missingDelimiterValue = row.relativePath,
                    )
                }
                insert to row.relativePath
            }
        }
    }

    if (suggestions.isEmpty()) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        suggestions.take(4).forEach { (insert, path) ->
            AssistChip(
                onClick = {
                    vm.replaceRange(
                        start = openOffset,
                        end = cursor,
                        text = "[[$insert]]",
                    )
                },
                label = {
                    Text(
                        text = path,
                        maxLines = 1,
                    )
                },
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}
