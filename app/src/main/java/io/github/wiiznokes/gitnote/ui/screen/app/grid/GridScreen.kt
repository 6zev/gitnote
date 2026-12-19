package io.github.wiiznokes.gitnote.ui.screen.app.grid

import android.annotation.SuppressLint
import android.util.Log
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.ui.component.CustomDropDown
import io.github.wiiznokes.gitnote.ui.component.FastScrollThumb
import io.github.wiiznokes.gitnote.ui.component.rememberHighlightedPreview
import io.github.wiiznokes.gitnote.ui.component.CustomDropDownModel
import io.github.wiiznokes.gitnote.ui.model.EditType
import io.github.wiiznokes.gitnote.ui.model.FileExtension
import io.github.wiiznokes.gitnote.ui.model.GridNote
import io.github.wiiznokes.gitnote.ui.model.NoteViewType
import io.github.wiiznokes.gitnote.manager.preprocessForGrid
import io.github.wiiznokes.gitnote.ui.component.AttachmentThumbnail
import io.github.wiiznokes.gitnote.ui.model.notePreviewContent
import io.github.wiiznokes.gitnote.ui.screen.app.DrawerScreen
import io.github.wiiznokes.gitnote.ui.viewmodel.GridViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch


private const val TAG = "GridScreen"

private const val maxOffset = -500f
internal val topBarHeight = 80.dp

internal val topSpacerHeight = topBarHeight + 40.dp + 15.dp

@SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
@Composable
fun GridScreen(
    tagFilterRequest: String? = null,
    onTagFilterConsumed: () -> Unit = {},
    onSettingsClick: () -> Unit,
    onEditClick: (Note, EditType) -> Unit,
    onOpenHistory: (String) -> Unit,
    onOpenDeletedNotes: () -> Unit,
    onOpenConflicts: () -> Unit,
    onDailyNoteClick: () -> Unit,
) {

    val vm: GridViewModel = viewModel()

    LaunchedEffect(tagFilterRequest) {
        if (tagFilterRequest != null) {
            vm.setTagFilter(tagFilterRequest)
            onTagFilterConsumed()
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    ModalNavigationDrawer(drawerState = drawerState, drawerContent = {
        ModalDrawerSheet {
            DrawerScreen(
                drawerState = drawerState,
                currentNoteFolderRelativePath = vm.currentNoteFolderRelativePath.collectAsStateWithLifecycle().value,
                drawerFolders = vm.drawerFolders.collectAsStateWithLifecycle().value,
                openFolder = vm::openFolder,
                deleteFolder = vm::deleteFolder,
                createNoteFolder = vm::createNoteFolder,
                tags = vm.tagCounts.collectAsStateWithLifecycle().value,
                selectedTag = vm.selectedTag.collectAsStateWithLifecycle().value,
                onTagClick = vm::setTagFilter,
            )
        }
    }) {

        val selectedNotes by vm.selectedNotes.collectAsStateWithLifecycle()

        if (selectedNotes.isNotEmpty()) {
            BackHandler {
                vm.unselectAllNotes()
            }
        }

        val noteViewType by vm.prefs.noteViewType.getAsState()

        val searchFocusRequester = remember { FocusRequester() }

        // in the view model so it survives the trip to the editor and back
        val offset = vm.topBarOffset

        Scaffold(
            contentWindowInsets = WindowInsets.safeContent,
            containerColor = MaterialTheme.colorScheme.background,
            floatingActionButton = {

                if (selectedNotes.isEmpty()) {
                    FloatingActionButtons(
                        vm = vm,
                        onDailyNoteClick = onDailyNoteClick,
                        // pass the state, not its value: reading it here would
                        // recompose the whole screen on every scroll delta
                        offset = offset,
                        onEditClick = onEditClick,
                    )
                }

            }) { padding ->

            val nestedScrollConnection = rememberNestedScrollConnection(
                offset = offset,
            )


            GridView(
                vm = vm,
                selectedTag = vm.selectedTag.collectAsStateWithLifecycle().value,
                onClearTag = { vm.setTagFilter(null) },
                onEditClick = onEditClick,
                onOpenHistory = onOpenHistory,
                selectedNotes = selectedNotes,
                nestedScrollConnection = nestedScrollConnection,
                padding = padding,
                noteViewType = noteViewType,
            )

            TopBar(
                offset = offset,
                selectedNotesNumber = selectedNotes.size,
                drawerState = drawerState,
                onSettingsClick = onSettingsClick,
                searchFocusRequester = searchFocusRequester,
                padding = padding,
                onReloadDatabase = {
                    vm.reloadDatabase()
                },
                query = vm.query.collectAsStateWithLifecycle().value,
                clearQuery = vm::clearQuery,
                search = vm::search,
                noteViewType = noteViewType,
                syncState = vm.syncState.collectAsStateWithLifecycle().value,
                consumeOkSyncState = vm::consumeOkSyncState,
                isReadOnlyModeActive = vm.prefs.isReadOnlyModeActive.getAsState().value,
                updateSettings = vm::updateSettings,
                unselectAllNotes = vm::unselectAllNotes,
                deleteSelectedNotes = vm::deleteSelectedNotes,
                pinSelectedNotes = { vm.setPinnedSelected(true) },
                unpinSelectedNotes = { vm.setPinnedSelected(false) },
                sortOrder = vm.prefs.sortOrder.getAsState().value,
                onSortOrderChange = { order ->
                    vm.updateSettings { sortOrder.update(order) }
                },
                onOpenDeletedNotes = onOpenDeletedNotes,
                onOpenConflicts = onOpenConflicts,
            )

        }
    }
}


@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalMaterialApi::class,
    ExperimentalComposeUiApi::class
)
@Composable
private fun GridView(
    vm: GridViewModel,
    selectedTag: String?,
    onClearTag: () -> Unit,
    nestedScrollConnection: NestedScrollConnection,
    onEditClick: (Note, EditType) -> Unit,
    onOpenHistory: (String) -> Unit,
    selectedNotes: List<Note>,
    padding: PaddingValues,
    noteViewType: NoteViewType,
) {
    val gridNotes = vm.gridNotes.collectAsLazyPagingItems()
    val query = vm.query.collectAsStateWithLifecycle()
    val currentNoteFolderRelativePath by vm.currentNoteFolderRelativePath.collectAsStateWithLifecycle()

    val selectionActive = selectedNotes.isNotEmpty()
    val selectedPaths = remember(selectedNotes) {
        selectedNotes.mapTo(HashSet()) { it.relativePath }
    }
    val pinnedPaths by vm.pinnedPaths.collectAsStateWithLifecycle()
    val onTogglePin = remember(vm) {
        { note: Note -> vm.togglePin(note.relativePath) }
    }

    // Stable callbacks so the note items can skip recomposition: passing the
    // view model or the selected-notes list down made every visible card
    // recompose whenever the selection (or anything above) changed.
    val onNoteClick = remember(vm, onEditClick, selectionActive, selectedPaths) {
        { gridNote: GridNote ->
            if (!selectionActive) {
                // pages carry only a content preview: fetch the full note
                vm.openNote(gridNote) { note ->
                    onEditClick(note, EditType.Update)
                }
            } else {
                vm.selectNote(
                    gridNote.note,
                    add = gridNote.note.relativePath !in selectedPaths,
                )
            }
        }
    }
    val onDeleteNote = remember(vm) {
        { note: Note -> vm.deleteNote(note) }
    }
    val onSelectNote = remember(vm) {
        { note: Note -> vm.selectNote(note, add = true) }
    }
    var moveTarget by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Note?>(null)
    }
    val moveDialogExpanded = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    val onMoveNote = remember(vm) {
        { note: Note ->
            moveTarget = note
            moveDialogExpanded.value = true
        }
    }


    val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
    val pullRefreshState = rememberPullRefreshState(isRefreshing, {
        Log.d(TAG, "pull refresh")
        vm.refresh()
    })

    val showFullPathOfNotes = vm.prefs.showFullPathOfNotes.getAsState()

    Box {


        val commonModifier = Modifier
            .fillMaxSize()
            .pullRefresh(pullRefreshState)
            .nestedScroll(nestedScrollConnection)

        // Scroll back to the top only when the view itself changes
        // (folder, tag or search query). This effect also runs when the
        // grid is recreated after returning from a note; scrolling then
        // threw away the position the user left the list at.
        val viewKey = listOf(
            currentNoteFolderRelativePath,
            selectedTag.orEmpty(),
            query.value,
        ).joinToString("\u0000")
        LaunchedEffect(viewKey) {
            val last = vm.lastGridViewKey
            vm.lastGridViewKey = viewKey
            if (last != null && last != viewKey) {
                vm.topBarOffset.floatValue = 0f
                if (noteViewType == NoteViewType.Grid) {
                    vm.gridScrollState.scrollToItem(index = 0)
                } else {
                    vm.listScrollState.scrollToItem(index = 0)
                }
            }
        }

        when (noteViewType) {
            NoteViewType.Grid -> {
                val gridState = vm.gridScrollState

                GridNotesView(
                    gridNotes = gridNotes,
                    selectedTag = selectedTag,
                    onClearTag = onClearTag,
                    repoPath = remember { vm.prefs.repoPathBlocking() },
                    gridState = gridState,
                    modifier = commonModifier,
                    selectionActive = selectionActive,
                    showFullPathOfNotes = showFullPathOfNotes.value,
                    currentNoteFolderRelativePath = currentNoteFolderRelativePath,
                    onNoteClick = onNoteClick,
                    onDeleteNote = onDeleteNote,
                    onSelectNote = onSelectNote,
                    onOpenHistory = onOpenHistory,
                    selectedPaths = selectedPaths,
                    pinnedPaths = pinnedPaths,
                    onTogglePin = onTogglePin,
                    onMoveNote = onMoveNote,
                    vm = vm,
                )
            }

            NoteViewType.List -> {
                val listState = vm.listScrollState

                NoteListView(
                    gridNotes = gridNotes,
                    selectedTag = selectedTag,
                    onClearTag = onClearTag,
                    repoPath = remember { vm.prefs.repoPathBlocking() },
                    listState = listState,
                    modifier = commonModifier,
                    selectionActive = selectionActive,
                    currentNoteFolderRelativePath = currentNoteFolderRelativePath,
                    onNoteClick = onNoteClick,
                    onDeleteNote = onDeleteNote,
                    onSelectNote = onSelectNote,
                    onOpenHistory = onOpenHistory,
                    selectedPaths = selectedPaths,
                    pinnedPaths = pinnedPaths,
                    onTogglePin = onTogglePin,
                    onMoveNote = onMoveNote,
                )
            }
        }

        // fast-scroll thumb for the notes grid/list, clear of the search
        // bar above and the FABs below
        val thumbModifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(
                top = topBarHeight + padding.calculateTopPadding() + 8.dp,
                bottom = 104.dp,
                end = 2.dp,
            )
        when (noteViewType) {
            NoteViewType.Grid -> GridFastScroll(
                state = vm.gridScrollState,
                modifier = thumbModifier,
            )
            NoteViewType.List -> ListFastScroll(
                state = vm.listScrollState,
                modifier = thumbModifier,
            )
        }

        // fix me: https://stackoverflow.com/questions/74594418/pullrefreshindicator-overlaps-with-scrollabletabrow
        io.github.wiiznokes.gitnote.ui.component.PickFolderDialog(
            expanded = moveDialogExpanded,
            onSelectedFolder = { folder ->
                moveTarget?.let { vm.moveNote(it, folder) }
                moveTarget = null
            },
        )

        PullRefreshIndicator(
            refreshing = isRefreshing,
            state = pullRefreshState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topBarHeight + padding.calculateTopPadding()),
            backgroundColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            scale = true
        )
    }

}


@Composable
private fun GridNotesView(
    gridNotes: LazyPagingItems<GridNote>,
    selectedTag: String?,
    onClearTag: () -> Unit,
    repoPath: String,
    gridState: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
    selectionActive: Boolean,
    showFullPathOfNotes: Boolean,
    currentNoteFolderRelativePath: String,
    onNoteClick: (GridNote) -> Unit,
    onDeleteNote: (Note) -> Unit,
    onSelectNote: (Note) -> Unit,
    onOpenHistory: (String) -> Unit,
    selectedPaths: Set<String>,
    pinnedPaths: Set<String>,
    onTogglePin: (Note) -> Unit,
    onMoveNote: (Note) -> Unit,
    vm: GridViewModel,
) {


    val noteMinWidth = vm.prefs.noteMinWidth.getAsState()
    val showFullNoteHeight = vm.prefs.showFullNoteHeight.getAsState()

    LazyVerticalStaggeredGrid(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 3.dp),
        columns = StaggeredGridCells.Adaptive(noteMinWidth.value.size.dp),
        state = gridState
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Spacer(modifier = Modifier.height(topSpacerHeight))
        }

        if (selectedTag != null) {
            item(span = StaggeredGridItemSpan.FullLine, key = "tag-filter") {
                TagFilterChip(selectedTag, onClearTag)
            }
        }

        items(
            count = gridNotes.itemCount,
            key = gridNotes.itemKey { it.note.relativePath },
            contentType = { "note" }
        ) { index ->
            val gridNote = gridNotes[index] ?: return@items

            // Note.equals only compares the id, so title/preview are passed
            // as plain params: otherwise a skippable card would keep showing
            // the old content after the note is edited.
            val title = remember(
                gridNote.note.relativePath,
                gridNote.isUnique,
                showFullPathOfNotes,
                currentNoteFolderRelativePath,
            ) {
                if (showFullPathOfNotes || !gridNote.isUnique) {
                    if (currentNoteFolderRelativePath.isEmpty()) {
                        gridNote.note.relativePath
                    } else {
                        gridNote.note.relativePath.substring(currentNoteFolderRelativePath.length + 1)
                    }
                } else {
                    gridNote.note.nameWithoutExtension()
                }
            }
            // The card height is capped unless the user asked for the full
            // height: do not parse/layout the whole note (up to 2 MB) for
            // the part that is clipped away anyway. The note object itself
            // keeps its full content for the editor.
            val previewContent = remember(gridNote.note.content, showFullNoteHeight.value) {
                // wikilinks/tags/frontmatter/images are rewritten for the
                // card: no raw [[syntax]], no broken-image placeholder
                preprocessForGrid(
                    notePreviewContent(gridNote.note.content, showFullNoteHeight.value)
                )
            }

            NoteCard(
                gridNote = gridNote,
                title = title,
                previewContent = previewContent,
                repoPath = repoPath,
                firstImagePath = gridNote.note.firstImagePath,
                selectionActive = selectionActive,
                showFullNoteHeight = showFullNoteHeight.value,
                onNoteClick = onNoteClick,
                onDeleteNote = onDeleteNote,
                onSelectNote = onSelectNote,
                onOpenHistory = onOpenHistory,
                selected = gridNote.note.relativePath in selectedPaths,
                pinned = gridNote.note.relativePath in pinnedPaths,
                onTogglePin = onTogglePin,
                onMoveNote = onMoveNote,
                modifier = Modifier.padding(3.dp)
            )
        }

        item(span = StaggeredGridItemSpan.FullLine) {
            Spacer(modifier = Modifier.height(topBarHeight + 10.dp))
        }
    }
}

@Composable
private fun NoteCard(
    gridNote: GridNote,
    title: String,
    previewContent: String,
    repoPath: String,
    firstImagePath: String,
    selectionActive: Boolean,
    showFullNoteHeight: Boolean,
    onNoteClick: (GridNote) -> Unit,
    onDeleteNote: (Note) -> Unit,
    onSelectNote: (Note) -> Unit,
    onOpenHistory: (String) -> Unit,
    selected: Boolean,
    pinned: Boolean,
    onTogglePin: (Note) -> Unit,
    onMoveNote: (Note) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dropDownExpanded = remember {
        mutableStateOf(false)
    }

    val clickPosition = remember {
        mutableStateOf(Offset.Zero)
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = if (dropDownExpanded.value) {
            BorderStroke(
                width = 2.dp, color = MaterialTheme.colorScheme.primary
            )
        } else if (selected) {
            BorderStroke(
                width = 2.dp, color = MaterialTheme.colorScheme.onSurface
            )
        } else {
            BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(1000.dp)
            )
        },
        modifier = modifier
            .sizeIn(
                maxHeight = if (showFullNoteHeight) Dp.Unspecified else 500.dp
            )
            .combinedClickable(onLongClick = {
                dropDownExpanded.value = true
            }, onClick = {
                onNoteClick(gridNote)
            })
            .pointerInteropFilter {
                // only the initial touch matters for the dropdown position:
                // writing this state on every move event (i.e. while
                // scrolling) recomposed the dropdown for nothing
                if (it.action == MotionEvent.ACTION_DOWN) {
                    clickPosition.value = Offset(it.x, it.y)
                }
                false
            },
    ) {
        Box {

            NoteActionsDropdown(
                gridNote = gridNote,
                selectionActive = selectionActive,
                onDeleteNote = onDeleteNote,
                onSelectNote = onSelectNote,
                onOpenHistory = onOpenHistory,
                pinned = pinned,
                onTogglePin = onTogglePin,
                onMoveNote = onMoveNote,
                dropDownExpanded = dropDownExpanded,
                clickPosition = clickPosition
            )

            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.Top,
                horizontalAlignment = Alignment.Start,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    if (pinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                if (firstImagePath.isNotEmpty()) {
                    AttachmentThumbnail(
                        repoPath = repoPath,
                        relativePath = firstImagePath,
                        lastModifiedTimeMillis = gridNote.note.lastModifiedTimeMillis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .padding(bottom = 6.dp),
                    )
                }

                if (gridNote.note.fileExtension() is FileExtension.Md) {

                    MarkdownCustom(
                        content = previewContent,
                        onClick = { onNoteClick(gridNote) }
                    )
                } else {
                    // code files preview with MT colours, like the editor
                    val highlighted = rememberHighlightedPreview(
                        previewContent,
                        gridNote.note.fileExtension().text,
                    )
                    if (highlighted != null) {
                        Text(
                            text = highlighted,
                            modifier = Modifier,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    } else {
                        Text(
                            text = previewContent,
                            modifier = Modifier,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun NoteActionsDropdown(
    gridNote: GridNote,
    selectionActive: Boolean,
    onDeleteNote: (Note) -> Unit,
    onSelectNote: (Note) -> Unit,
    onOpenHistory: (String) -> Unit,
    pinned: Boolean,
    onTogglePin: (Note) -> Unit,
    onMoveNote: (Note) -> Unit,
    dropDownExpanded: MutableState<Boolean>,
    clickPosition: MutableState<Offset>,
) {

    val deleteText = stringResource(R.string.delete_this_note)
    val selectText = stringResource(R.string.select_multiple_notes)
    val historyText = stringResource(R.string.note_history)
    val pinText = stringResource(if (pinned) R.string.unpin_note else R.string.pin_note)
    val options = remember(
        gridNote.note.relativePath,
        selectionActive,
        deleteText,
        selectText,
        historyText,
        pinText,
        onDeleteNote,
        onSelectNote,
        onOpenHistory,
        onTogglePin,
    ) {
        listOf(
            CustomDropDownModel(
                text = pinText,
                onClick = { onTogglePin(gridNote.note) }),
            CustomDropDownModel(
                text = "Move to folder",
                onClick = { onMoveNote(gridNote.note) }),
            CustomDropDownModel(
                text = historyText,
                onClick = { onOpenHistory(gridNote.note.relativePath) }),
            CustomDropDownModel(
                text = deleteText,
                onClick = { onDeleteNote(gridNote.note) }),
            if (!selectionActive) CustomDropDownModel(
                text = selectText,
                onClick = { onSelectNote(gridNote.note) }) else null,
        )
    }

    // need this box for clickPosition
    Box {
        CustomDropDown(
            expanded = dropDownExpanded,
            shape = MaterialTheme.shapes.medium,
            options = options,
            clickPosition = clickPosition
        )
    }
}

// https://stackoverflow.com/questions/73079388/android-jetpack-compose-keyboard-not-close
// https://medium.com/@debdut.saha.1/top-app-bar-animation-using-nestedscrollconnection-like-facebook-jetpack-compose-b446c109ee52
// todo: fix scroll is blocked when the full size of the grid is the screen,
//  the stretching will cause tbe offset to not change
@Composable
private fun rememberNestedScrollConnection(
    offset: MutableFloatState,
): NestedScrollConnection {


    val keyboardController = LocalSoftwareKeyboardController.current

    return remember {
        var shouldBlock = false
        var keyboardHidden = false

        object : NestedScrollConnection {
            fun calculateOffset(delta: Float): Offset {
                val newOffset = (offset.floatValue + delta).coerceIn(maxOffset, 0f)
                // writing the same clamped value on every scroll delta
                // invalidated the top bar layout for nothing during a fling
                if (newOffset != offset.floatValue) {
                    offset.floatValue = newOffset
                }
                return Offset.Zero
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!shouldBlock && !keyboardHidden) {
                    keyboardHidden = true
                    keyboardController?.hide()
                }

                return calculateOffset(available.y)
            }

            override fun onPostScroll(
                consumed: Offset, available: Offset, source: NestedScrollSource
            ): Offset {
                //Log.d(TAG, "onPostScroll(consumed: ${consumed.y}, available: ${available.y})")
                return calculateOffset(available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                shouldBlock = true
                return super.onPreFling(available)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                shouldBlock = false
                keyboardHidden = false
                return super.onPostFling(consumed, available)
            }

        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TagFilterChip(tag: String, onClear: () -> Unit) {
    androidx.compose.material3.FilterChip(
        selected = true,
        onClick = onClear,
        label = { Text(text = "#$tag") },
        trailingIcon = {
            androidx.compose.material3.Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "clear tag filter",
                modifier = Modifier.size(16.dp),
            )
        },
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/**
 * Fast-scroll thumb for the notes grid. Reads layout info in this leaf
 * only, so scrolling recomposes the thumb, not the whole grid. Position
 * comes from the state's [ScrollIndicatorState] (Compose's own estimate
 * for lazy layouts); dragging jumps by item index among the notes paging
 * has loaded so far.
 */
@Composable
private fun GridFastScroll(
    state: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
) {
    val layoutInfo = state.layoutInfo
    val scope = rememberCoroutineScope()
    NotesFastScroll(
        totalItems = layoutInfo.totalItemsCount,
        visibleItems = layoutInfo.visibleItemsInfo.size,
        indicator = state.scrollIndicatorState,
        firstVisibleIndex = state.firstVisibleItemIndex,
        onScrollToIndex = { index ->
            scope.launch { state.scrollToItem(index) }
        },
        modifier = modifier,
    )
}

/** Fast-scroll thumb for the notes list; see [GridFastScroll]. */
@Composable
private fun ListFastScroll(
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val layoutInfo = state.layoutInfo
    val scope = rememberCoroutineScope()
    NotesFastScroll(
        totalItems = layoutInfo.totalItemsCount,
        visibleItems = layoutInfo.visibleItemsInfo.size,
        indicator = state.scrollIndicatorState,
        firstVisibleIndex = state.firstVisibleItemIndex,
        onScrollToIndex = { index ->
            scope.launch { state.scrollToItem(index) }
        },
        modifier = modifier,
    )
}

@Composable
private fun NotesFastScroll(
    totalItems: Int,
    visibleItems: Int,
    indicator: ScrollIndicatorState?,
    firstVisibleIndex: Int,
    onScrollToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (totalItems <= visibleItems || visibleItems == 0) return
    val maxFirstIndex = (totalItems - visibleItems).coerceAtLeast(1)
    val fraction = if (indicator != null && indicator.contentSize > indicator.viewportSize) {
        indicator.scrollOffset.toFloat() /
            (indicator.contentSize - indicator.viewportSize)
    } else {
        firstVisibleIndex.toFloat() / maxFirstIndex
    }.coerceIn(0f, 1f)
    val thumbFraction = if (indicator != null && indicator.contentSize > 0) {
        indicator.viewportSize.toFloat() / indicator.contentSize
    } else {
        visibleItems.toFloat() / totalItems
    }
    // Freeze the fraction->index mapping for the whole drag: paging
    // loads more notes mid-drag, totalItems grows, and the same finger
    // position suddenly mapped much further, making the list jump.
    var frozenMaxFirst by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Int?>(null)
    }
    FastScrollThumb(
        fraction = fraction,
        thumbFraction = thumbFraction,
        label = "${(fraction * 100).roundToInt()}%",
        onDragFraction = { f ->
            val maxFirst = frozenMaxFirst ?: maxFirstIndex
            onScrollToIndex(
                (f * maxFirst).roundToInt().coerceIn(0, totalItems - 1)
            )
        },
        modifier = modifier,
        onDragStart = { frozenMaxFirst = maxFirstIndex },
        onDragEnd = { frozenMaxFirst = null },
    )
}
