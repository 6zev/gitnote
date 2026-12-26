package io.github.wiiznokes.gitnote.ui.screen.app.edit

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.TextFormat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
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
import io.github.wiiznokes.gitnote.manager.wikiQueryAtCursor
import io.github.wiiznokes.gitnote.manager.extensionType
import io.github.wiiznokes.gitnote.manager.findMatches
import io.github.wiiznokes.gitnote.manager.fractionOffset
import io.github.wiiznokes.gitnote.manager.offsetFraction
import io.github.wiiznokes.gitnote.manager.parseOutline
import io.github.wiiznokes.gitnote.ui.component.CodeEditor
import io.github.wiiznokes.gitnote.ui.component.CodeEditorFastScroll
import io.github.wiiznokes.gitnote.ui.component.CodeEditorState
import io.github.wiiznokes.gitnote.ui.component.CodeViewer
import io.github.wiiznokes.gitnote.ui.component.CodeViewerFastScroll
import io.github.wiiznokes.gitnote.ui.component.CodeViewerState
import io.github.wiiznokes.gitnote.ui.component.EditorScrollTracker
import io.github.wiiznokes.gitnote.ui.component.FastScrollThumb
import io.github.wiiznokes.gitnote.ui.component.FindHighlightState
import io.github.wiiznokes.gitnote.ui.component.FindHighlightTransformation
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
import kotlin.math.roundToInt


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

    // hoisted so the fast-scroll thumb and find/outline jumps can drive
    // the locked markdown preview; kept across lock/unlock per note
    val previewScrollState = rememberSaveable(
        vm.previousNote.relativePath,
        saver = ScrollState.Saver,
    ) { ScrollState(0) }

    // reconstructed editor scroll position for the fast-scroll thumb:
    // nested-scroll deltas + caret line metrics (see EditorScrollTracker)
    val editorScrollTracker = remember(vm.previousNote.relativePath) {
        EditorScrollTracker()
    }

    // locked code files render in a native selectable TextView viewer
    // (see CodeViewer) so select-all covers the whole file
    val codeViewerState = remember(vm.previousNote.relativePath) {
        CodeViewerState()
    }
    val isLockedCode = isReadOnlyModeActive && vm !is MarkDownVM &&
        extension.isCode()

    // code files edit in a native EditText (see CodeEditor): the Compose
    // field relayouts the whole file per keystroke/scroll frame
    val codeEditorState = remember(vm.previousNote.relativePath) {
        CodeEditorState()
    }
    val isCodeEditor = !isReadOnlyModeActive && vm !is MarkDownVM &&
        extension.isCode()

    var showFind by rememberSaveable { mutableStateOf(false) }
    val findHighlight = remember(vm.previousNote.relativePath) {
        FindHighlightState()
    }
    var showOutline by rememberSaveable { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current

    // Read mode and leaving the note must dismiss the keyboard: the
    // native editor keeps IME focus across the mode switch, so the
    // keyboard stayed up over the read view and even the note list.
    fun hideKeyboard() {
        keyboardController?.hide()
        val imm = context.getSystemService(
            android.content.Context.INPUT_METHOD_SERVICE
        ) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(
            (context as? android.app.Activity)?.window?.decorView?.windowToken,
            0,
        )
    }
    LaunchedEffect(isReadOnlyModeActive) {
        if (isReadOnlyModeActive) hideKeyboard()
    }
    DisposableEffect(Unit) {
        onDispose { hideKeyboard() }
    }

    /**
     * Jump to a char offset: caret in the editor, fraction in preview.
     * Find jumps pass [focusEditor] = false: the selection still marks
     * the current match and scrolls it into view, but focus stays in
     * the find query field, so typing more query text can never
     * replace the selected match in the document. Focus returns to
     * the editor when the find bar closes.
     */
    fun jumpToOffset(offset: Int, length: Int = 0, focusEditor: Boolean = true) {
        if (isReadOnlyModeActive && vm is MarkDownVM) {
            val textLength = vm.content.value.text.length
            val fraction = offsetFraction(offset, textLength)
            scope.launch {
                val max = previewScrollState.maxValue
                if (max > 0 && max != Int.MAX_VALUE) {
                    previewScrollState.scrollTo((max * fraction).roundToInt())
                }
            }
            // keep the caret in sync so unlocking lands at the same place
            vm.setSelection(TextRange(offset, offset + length))
        } else if (isLockedCode) {
            codeViewerState.scrollToOffset(offset)
            vm.setSelection(TextRange(offset, offset + length))
        } else if (isCodeEditor) {
            vm.setSelection(TextRange(offset, offset + length))
            codeEditorState.scrollToOffset(
                offset, length, requestFocus = focusEditor
            )
        } else {
            vm.setSelection(TextRange(offset, offset + length))
            editorScrollTracker.reconcileSelection(
                TextRange(offset, offset + length)
            )
            if (focusEditor) textFocusRequester.requestFocus()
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
                                Icons.Default.Visibility
                            } else {
                                Icons.Default.Edit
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
            if (vm.name.value.text.isNotEmpty() && !showFind) {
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
                            previewScrollState = previewScrollState,
                            editorScrollTracker = editorScrollTracker,
                            findHighlight = findHighlight,
                        )
                    }

                    else -> {
                        if (isLockedCode) {
                            LockedCodeContent(
                                vm = vm,
                                state = codeViewerState,
                                initialFraction = codeEditorState.fraction,
                            )
                        } else if (isCodeEditor) {
                            CodeEditorContent(
                                vm = vm,
                                state = codeEditorState,
                                viewerState = codeViewerState,
                            )
                        } else {
                            GenericTextField(
                                vm = vm,
                                textFocusRequester = textFocusRequester,
                                onFinished = onFinished,
                                isReadOnlyModeActive = isReadOnlyModeActive,
                                textContent = vm.content,
                                scrollTracker = editorScrollTracker,
                                findHighlight = findHighlight,
                            )
                        }
                    }
                }

                // draggable fast-scroll thumb on the right edge of the file;
                // hidden while find is open so its hit strip cannot cover
                // the find bar buttons
                if (showFind) {
                    // no thumb
                } else if (isReadOnlyModeActive && vm is MarkDownVM) {
                    PreviewFastScroll(
                        scrollState = previewScrollState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 4.dp, bottom = 88.dp),
                    )
                } else if (isLockedCode) {
                    CodeViewerFastScroll(
                        state = codeViewerState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 4.dp, bottom = 88.dp),
                    )
                } else if (isCodeEditor) {
                    CodeEditorFastScroll(
                        state = codeEditorState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 4.dp, bottom = 88.dp),
                        onDragStart = {
                            codeEditorState.requestFocus()
                            keyboardController?.hide()
                        },
                    )
                } else {
                    EditorFastScroll(
                        vm = vm,
                        scrollTracker = editorScrollTracker,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 4.dp, bottom = 88.dp),
                        onDragStart = {
                            textFocusRequester.requestFocus()
                            keyboardController?.hide()
                        },
                    )
                }
            }

            if (showFind) {
                FindReplaceBar(
                    vm = vm,
                    isReadOnlyModeActive = isReadOnlyModeActive,
                    onJump = { offset, length ->
                        jumpToOffset(offset, length, focusEditor = false)
                    },
                    onMatchesChanged = { found, current, index, query, caseSensitive ->
                        findHighlight.update(found, current, index, query, caseSensitive)
                        codeViewerState.findMatches = found
                        codeViewerState.currentMatch = current
                        codeEditorState.findMatches = found
                        codeEditorState.currentMatch = current
                    },
                    onClose = {
                        showFind = false
                        findHighlight.clear()
                        codeViewerState.findMatches = emptyList()
                        codeViewerState.currentMatch = null
                        codeEditorState.findMatches = emptyList()
                        codeEditorState.currentMatch = null
                        // hand focus back to the editor at the current
                        // match selection; read mode never takes focus
                        if (!isReadOnlyModeActive) {
                            if (isCodeEditor) {
                                codeEditorState.requestFocus()
                            } else {
                                textFocusRequester.requestFocus()
                            }
                        }
                    },
                    onReplaced = { count ->
                        uiHelper.makeToast(
                            uiHelper.getString(R.string.replaced_count, count)
                        )
                    },
                )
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
                            onFindClick = { showFind = true },
                            onOutlineClick = { showOutline = true },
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
                        onFindClick = { showFind = true },
                        onOutlineClick = { showOutline = true },
                    )
                }
            }
        }
    }

    if (showOutline) {
        OutlineSheet(
            vm = vm,
            onJump = { offset ->
                showOutline = false
                jumpToOffset(offset)
            },
            onDismiss = { showOutline = false },
        )
    }
}

@Suppress("DEPRECATION") // value overload: see scrollTracker note below
@Composable
fun GenericTextField(
    vm: TextVM,
    textFocusRequester: FocusRequester,
    onFinished: () -> Unit,
    isReadOnlyModeActive: Boolean = false,
    textContent: State<TextFieldValue>,
    scrollTracker: EditorScrollTracker,
    findHighlight: FindHighlightState? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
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
    val textStyle = (codeTextStyle ?: LocalTextStyle.current)
        .copy(color = colorScheme.onBackground)
    val keyboardActions = remember(vm, onFinished) {
        KeyboardActions(
            onDone = { vm.save(onSuccess = onFinished) }
        )
    }
    val density = LocalDensity.current
    val topPaddingPx = with(density) { 8.dp.toPx() }
    val verticalPaddingPx = with(density) { 16.dp.toPx() }

    // Selection-only moves that scroll the field itself (find/outline
    // jumps, Ctrl+End, selection-handle drags past the edge) do not emit
    // nested-scroll deltas: reconcile from the caret line instead. This is
    // a no-op while the selection is visible, so scrolling away from the
    // caret by hand is not undone.
    LaunchedEffect(textContent.value.selection) {
        scrollTracker.reconcileSelection(textContent.value.selection)
    }

    // BasicTextField rather than the Material3 TextField: same editing
    // core and TextFieldValue state ownership, but it reports text layout
    // metrics and lets the nested-scroll tracker observe the deltas the
    // field consumes. The Material3 wrapper exposes neither, which is why
    // the first fast-scroll thumb could only follow the caret and stayed
    // at the top while scrolling a locked file.
    CompositionLocalProvider(
        LocalTextSelectionColors provides TextSelectionColors(
            handleColor = colorScheme.primary,
            backgroundColor = colorScheme.primary.copy(alpha = 0.3f),
        )
    ) {
        BasicTextField(
            modifier = Modifier
                .fillMaxSize()
                .background(colorScheme.background)
                .focusRequester(textFocusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        scrollTracker.reconcileSelection(
                            textContent.value.selection
                        )
                    }
                }
                .nestedScroll(scrollTracker.connection)
                .onSizeChanged { size ->
                    scrollTracker.onViewportSize(
                        heightPx = size.height,
                        topPaddingPx = topPaddingPx,
                        verticalPaddingPx = verticalPaddingPx,
                    )
                },
            value = textContent.value,
            onValueChange = { vm.onValueChange(it) },
            textStyle = textStyle,
            keyboardActions = keyboardActions,
            readOnly = isReadOnlyModeActive,
            visualTransformation = if (
                findHighlight != null && findHighlight.matches.isNotEmpty()
            ) {
                FindHighlightTransformation(
                    findHighlight.matches, findHighlight.current
                )
            } else {
                VisualTransformation.None
            },
            cursorBrush = SolidColor(colorScheme.primary),
            onTextLayout = { result ->
                scrollTracker.onTextLayout(result, textContent.value.selection)
            },
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // end padding keeps wrapped lines clear of the
                        // fast-scroll thumb overlay
                        .padding(start = 16.dp, end = 32.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    innerTextField()
                }
            },
        )
    }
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
    // the live caret as last reported by the field (see TextVM)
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
            // several notes share the name (nameCount comes with the row:
            // one query, not one extra query per suggestion)
            rows.map { row ->
                val name = row.fileName.substringBeforeLast(
                    '.',
                    missingDelimiterValue = row.fileName,
                )
                val insert = if (row.nameCount <= 1) {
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

/**
 * Code file editor leaf (native EditText), reads the content state here so
 * the rest of the screen does not recompose on text changes. Unlocking
 * restores the locked viewer's scroll fraction.
 */
@Composable
private fun CodeEditorContent(
    vm: TextVM,
    state: CodeEditorState,
    viewerState: CodeViewerState,
) {
    LaunchedEffect(Unit) {
        val viewerFraction = viewerState.fraction
        if (state.pendingFraction == null && viewerFraction > 0f) {
            state.pendingFraction = viewerFraction
        }
    }
    CodeEditor(
        value = vm.content.value,
        state = state,
        onValueChange = { vm.onValueChange(it) },
        onSelectionChange = { vm.setSelection(it) },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Locked code file body: native viewer leaf, reads the content state here
 * so the rest of the screen does not recompose on text changes.
 */
@Composable
private fun LockedCodeContent(
    vm: TextVM,
    state: CodeViewerState,
    initialFraction: Float,
) {
    LaunchedEffect(Unit) {
        if (state.pendingFraction == null && initialFraction > 0f) {
            state.pendingFraction = initialFraction
        }
    }
    CodeViewer(
        text = vm.content.value.text,
        state = state,
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Fast-scroll thumb for the editor field. Its position is the tracked
 * scroll position (see [EditorScrollTracker]), so it follows manual
 * scrolling; dragging moves the caret to the line at that scroll fraction,
 * which is what brings that part of the file into view.
 */
@Composable
private fun EditorFastScroll(
    vm: TextVM,
    scrollTracker: EditorScrollTracker,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit,
) {
    if (!scrollTracker.isScrollable) return
    val fraction = scrollTracker.fraction
    FastScrollThumb(
        fraction = fraction,
        thumbFraction = scrollTracker.thumbFraction,
        label = "${(fraction * 100).roundToInt()}%",
        onDragFraction = { f ->
            val length = vm.content.value.text.length
            val offset = scrollTracker.caretOffsetForFraction(f)
                ?: fractionOffset(f, length)
            vm.setSelection(TextRange(offset))
            scrollTracker.onCaretJump(offset)
        },
        modifier = modifier,
        onDragStart = onDragStart,
    )
}

/** Fast-scroll thumb for the locked markdown preview (real scroll). */
@Composable
private fun PreviewFastScroll(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val max = scrollState.maxValue
    if (max <= 0 || max == Int.MAX_VALUE) return
    val scope = rememberCoroutineScope()
    val fraction = scrollState.value.toFloat() / max
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val viewportPx = with(density) { maxHeight.toPx() }
        FastScrollThumb(
            fraction = fraction,
            thumbFraction = viewportPx / (viewportPx + max),
            label = "${(fraction * 100).roundToInt()}%",
            onDragFraction = { f ->
                scope.launch { scrollState.scrollTo((max * f).roundToInt()) }
            },
        )
    }
}

/**
 * Find & replace bar above the bottom bar. Matches are computed in this
 * leaf (debounced, off the main thread for the scan) so typing in the
 * note does not recompose the whole editor screen. Jumping selects the
 * match, which the field brings into view; in the locked preview the
 * jump is a fraction scroll (see EditScreen.jumpToOffset).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindReplaceBar(
    vm: TextVM,
    isReadOnlyModeActive: Boolean,
    onJump: (offset: Int, length: Int) -> Unit,
    onMatchesChanged: (List<IntRange>, IntRange?, Int, String, Boolean) -> Unit =
        { _, _, _, _, _ -> },
    onClose: () -> Unit,
    onReplaced: (Int) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val queryFocusRequester = remember { FocusRequester() }
    val findKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        queryFocusRequester.requestFocus()
        findKeyboard?.show()
    }
    var replacement by rememberSaveable { mutableStateOf("") }
    var caseSensitive by rememberSaveable { mutableStateOf(false) }

    val text = vm.content.value.text
    val debouncedQuery by produceState("", query) {
        delay(200)
        value = query
    }
    // Matches carry the query/case they were computed for, so a stale
    // list from the previous query is never treated as settled.
    val matchResult by produceState(
        initialValue = ("" to false) to emptyList<IntRange>(),
        text,
        debouncedQuery,
        caseSensitive,
    ) {
        val computed = withContext(Dispatchers.Default) {
            findMatches(text, debouncedQuery, caseSensitive)
        }
        value = (debouncedQuery to caseSensitive) to computed
    }
    val matches = matchResult.second
    val matchesSettled = matchResult.first == (debouncedQuery to caseSensitive)
    var replacing by remember { mutableStateOf(false) }

    val selection = vm.selection.value
    val currentIndex = matches.indexOfFirst {
        it.first == selection.min && it.last + 1 == selection.max
    }

    // Clearing the query clears the highlight at once, not after the
    // debounce + rescan round trip.
    LaunchedEffect(query) {
        if (query.isEmpty()) {
            onMatchesChanged(emptyList(), null, -1, "", caseSensitive)
        }
    }

    // Report matches for highlighting and jump to the first match as
    // soon as the query settles, instead of sitting at 0/N. The
    // auto-jump fires once per settled query/case pair only: matches
    // also change when the document is edited (replace), and jumping
    // then teleported from the last match back to the first.
    var autoJumpedFor by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(matches, debouncedQuery, caseSensitive) {
        val current = matches.getOrNull(currentIndex)
        onMatchesChanged(matches, current, currentIndex, debouncedQuery, caseSensitive)
        val key = debouncedQuery to caseSensitive
        if (matchesSettled && debouncedQuery.isNotEmpty() &&
            autoJumpedFor != key
        ) {
            autoJumpedFor = key
            if (matches.isNotEmpty() && currentIndex < 0) {
                val first = matches.firstOrNull { it.first >= selection.min }
                    ?: matches.first()
                onJump(first.first, first.last + 1 - first.first)
                // jump selects the match in the document; focus must
                // stay in the query field so typing edits the query
                queryFocusRequester.requestFocus()
            }
        }
    }
    LaunchedEffect(currentIndex, matches) {
        onMatchesChanged(
            matches, matches.getOrNull(currentIndex), currentIndex,
            debouncedQuery, caseSensitive,
        )
    }

    fun jumpNext() {
        if (matches.isEmpty()) return
        val next = matches.firstOrNull { it.first > selection.min } ?: matches.first()
        onJump(next.first, next.last + 1 - next.first)
        queryFocusRequester.requestFocus()
    }

    fun jumpPrevious() {
        if (matches.isEmpty()) return
        val previous = matches.lastOrNull { it.first < selection.min } ?: matches.last()
        onJump(previous.first, previous.last + 1 - previous.first)
        queryFocusRequester.requestFocus()
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp),
            ) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(queryFocusRequester),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.find_hint)) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { jumpNext() }),
                )
                Text(
                    text = when {
                        debouncedQuery.isEmpty() -> ""
                        matches.isEmpty() -> stringResource(R.string.find_no_matches)
                        else -> stringResource(
                            R.string.find_match_count,
                            if (currentIndex >= 0) currentIndex + 1 else 0,
                            matches.size,
                        )
                    },
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.widthIn(min = 44.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                FilterChip(
                    selected = caseSensitive,
                    onClick = { caseSensitive = !caseSensitive },
                    label = { Text("Aa") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(
                    onClick = ::jumpPrevious,
                    enabled = matches.isNotEmpty(),
                    modifier = Modifier.size(48.dp),
                ) {
                    SimpleIcon(imageVector = Icons.Default.KeyboardArrowUp)
                }
                IconButton(
                    onClick = ::jumpNext,
                    enabled = matches.isNotEmpty(),
                    modifier = Modifier.size(48.dp),
                ) {
                    SimpleIcon(imageVector = Icons.Default.KeyboardArrowDown)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    SimpleIcon(imageVector = Icons.Default.Close)
                }
            }
            if (!isReadOnlyModeActive) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(
                        start = 12.dp, end = 8.dp, bottom = 8.dp
                    ),
                ) {
                    TextField(
                        value = replacement,
                        onValueChange = { replacement = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            Text(stringResource(R.string.replace_hint))
                        },
                    )
                    TextButton(
                        enabled = currentIndex >= 0,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            val match = matches[currentIndex]
                            vm.replaceRange(match.first, match.last + 1, replacement)
                            val delta =
                                replacement.length - (match.last + 1 - match.first)
                            val next = matches.getOrNull(currentIndex + 1)
                            val previous = matches.getOrNull(currentIndex - 1)
                            when {
                                next != null -> onJump(
                                    next.first + delta,
                                    next.last + 1 - next.first,
                                )
                                // replaced the last match: stay at the
                                // end on the new last match instead of
                                // teleporting back to the first one
                                previous != null -> onJump(
                                    previous.first,
                                    previous.last + 1 - previous.first,
                                )
                            }
                            queryFocusRequester.requestFocus()
                        },
                    ) {
                        Text(stringResource(R.string.replace_one))
                    }
                    TextButton(
                        // only the settled query may replace: the raw
                        // query can be ahead of the debounced matches
                        // the count/highlight describe
                        enabled = matches.isNotEmpty() && matchesSettled &&
                            query == debouncedQuery && !replacing,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            replacing = true
                            vm.replaceAll(
                                debouncedQuery, replacement, caseSensitive
                            ) { count ->
                                replacing = false
                                if (count > 0) onReplaced(count)
                            }
                        },
                    ) {
                        Text(stringResource(R.string.replace_all))
                    }
                }
            }
        }
    }
}

/** Heading/declaration outline; tap an entry to jump to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutlineSheet(
    vm: TextVM,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val text = vm.content.value.text
    val extension = vm.previousNote.fileExtension().text
    val entries by produceState<List<io.github.wiiznokes.gitnote.manager.OutlineEntry>>(
        initialValue = emptyList(),
        text,
        extension,
    ) {
        value = withContext(Dispatchers.Default) {
            parseOutline(text, extension)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.outline),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.outline_empty),
                modifier = Modifier.padding(16.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp)
            ) {
                entries.forEach { entry ->
                    TextButton(
                        onClick = { onJump(entry.offset) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = entry.title,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = ((entry.level - 1) * 16).dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
