package io.github.wiiznokes.gitnote.ui.viewmodel

import android.util.Log
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.AppPreferences
import io.github.wiiznokes.gitnote.data.room.GRID_NOTE_PREVIEW_CHARS
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.data.room.NoteFolder
import io.github.wiiznokes.gitnote.data.room.RepoDatabase
import io.github.wiiznokes.gitnote.helper.NameValidation
import io.github.wiiznokes.gitnote.manager.StorageManager
import io.github.wiiznokes.gitnote.manager.normalizeTag
import io.github.wiiznokes.gitnote.manager.tagFromSearchQuery
import io.github.wiiznokes.gitnote.ui.model.FileExtension
import io.github.wiiznokes.gitnote.ui.model.GridNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class GridViewModel : ViewModel() {

    companion object {
        private const val TAG = "GridViewModel"
    }


    private val storageManager: StorageManager = MyApp.appModule.storageManager

    val prefs: AppPreferences = MyApp.appModule.appPreferences
    private val db: RepoDatabase = MyApp.appModule.repoDatabase
    private val dao = db.repoDatabaseDao
    val uiHelper = MyApp.appModule.uiHelper

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    /** Tag filter from the drawer / a tapped tag; null = no tag filter. */
    private val _selectedTag = MutableStateFlow<String?>(null)
    val selectedTag: StateFlow<String?> = _selectedTag.asStateFlow()

    fun setTagFilter(tag: String?) {
        _selectedTag.value = tag?.let { normalizeTag(it) }?.takeIf { it.isNotEmpty() }
    }

    /** Every indexed tag with its note count, for the drawer. */
    val tagCounts = dao.tagCounts().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    /** Pinned note paths, floated to the top by the grid queries. */
    val pinnedPaths: StateFlow<Set<String>> = prefs.pinnedPaths.getFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet()
    )

    fun togglePin(relativePath: String) {
        viewModelScope.launch {
            val current = prefs.pinnedPaths.get()
            prefs.pinnedPaths.update(
                if (relativePath in current) current - relativePath
                else current + relativePath
            )
        }
    }

    fun setPinnedSelected(pinned: Boolean) {
        val paths = selectedNotes.value.map { it.relativePath }.toSet()
        unselectAllNotes()
        viewModelScope.launch {
            val current = prefs.pinnedPaths.get()
            prefs.pinnedPaths.update(
                if (pinned) current + paths else current - paths
            )
        }
    }

    val syncState = storageManager.syncState

    fun consumeOkSyncState() {
        viewModelScope.launch {
            storageManager.consumeOkSyncState()
        }
    }

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()


    private val _currentNoteFolderRelativePath = MutableStateFlow(
        if (prefs.rememberLastOpenedFolder.getBlocking()) {
            prefs.lastOpenedFolder.getBlocking()
        } else {
            ""
        }
    )
    val currentNoteFolderRelativePath: StateFlow<String>
        get() = _currentNoteFolderRelativePath.asStateFlow()


    private val _selectedNotes: MutableStateFlow<List<Note>> = MutableStateFlow(emptyList())

    val selectedNotes: StateFlow<List<Note>>
        get() = _selectedNotes.asStateFlow()


    /**
     * Scroll positions of the grid/list and of the collapsing top bar.
     *
     * They live in the view model, not in the composition: navigating to
     * the editor disposes the grid, and a fresh `rememberLazy...State()`
     * on the way back started at the top instead of where the user left
     * the list.
     */
    val gridScrollState = LazyStaggeredGridState()
    val listScrollState = LazyListState()
    val topBarOffset = mutableFloatStateOf(0f)

    /** Folder/tag/query the scroll position belongs to (see GridScreen). */
    var lastGridViewKey: String? = null

    init {
        Log.d(TAG, "init")
    }

    suspend fun refreshSelectedNotes() {
        val selected = selectedNotes.value
        if (selected.isEmpty()) return
        val existing = dao.existingNotePaths(selected.map { it.relativePath }).toSet()
        _selectedNotes.emit(selected.filter { it.relativePath in existing })
    }

    fun refresh() {
        CoroutineScope(Dispatchers.IO).launch {
            _isRefreshing.emit(true)
            storageManager.updateDatabaseAndRepo()
            refreshSelectedNotes()
            _isRefreshing.emit(false)
        }
    }

    fun updateSettings(f: suspend AppPreferences.() -> Unit) {
        viewModelScope.launch { prefs.f() }
    }

    fun search(query: String) {
        // direct assignment: a launch per keystroke only adds dispatch
        // latency and can reorder rapid updates
        _query.value = query
    }

    fun clearQuery() {
        _query.value = ""
    }

    fun openFolder(relativePath: String) {
        // browsing folders and filtering by tag are two different views:
        // picking a folder leaves the tag view
        _selectedTag.value = null
        viewModelScope.launch {
            _currentNoteFolderRelativePath.emit(relativePath)
            prefs.lastOpenedFolder.update(relativePath)
        }
    }

    fun createNoteFolder(relativeParentPath: String, name: String): Boolean {
        if (!NameValidation.check(name)) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_invalid_name))
            return false
        }

        val relativePath = "$relativeParentPath/$name"

        val noteFolder = NoteFolder.new(
            relativePath = relativePath
        )

        if (noteFolder.toFolderFs(prefs.repoPathBlocking()).exist()) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_folder_already_exist))
            return false
        }

        CoroutineScope(Dispatchers.IO).launch {
            storageManager.createNoteFolder(noteFolder)
        }

        return true
    }


    /**
     * @param add true if the note must be selected, false otherwise
     */
    fun selectNote(note: Note, add: Boolean) {
        _selectedNotes.value = if (add) {
            selectedNotes.value.plus(note)
        } else {
            selectedNotes.value.minus(note)
        }
    }

    fun unselectAllNotes() {
        _selectedNotes.value = emptyList()
    }

    fun deleteSelectedNotes() {
        CoroutineScope(Dispatchers.IO).launch {
            val currentSelectedNotes = selectedNotes.value
            unselectAllNotes()
            storageManager.deleteNotes(currentSelectedNotes)
        }
    }

    private var openingNotePath: String? = null

    /**
     * Open a note from the grid/list. Pages only carry a content preview
     * (see GRID_NOTE_PREVIEW_CHARS), so the full note is fetched here;
     * handing the preview to the editor would truncate the file on save.
     */
    fun openNote(gridNote: GridNote, onReady: (Note) -> Unit) {
        val path = gridNote.note.relativePath
        if (openingNotePath == path) return
        openingNotePath = path
        viewModelScope.launch {
            try {
                val full = withContext(Dispatchers.IO) { dao.getNote(path) }
                if (full != null) {
                    onReady(full)
                } else {
                    uiHelper.makeToast(uiHelper.getString(R.string.note_not_found))
                }
            } finally {
                openingNotePath = null
            }
        }
    }

    /** Move a note to [folder] ("" = root), keeping name and content. */
    fun moveNote(note: Note, folder: String) {
        viewModelScope.launch {
            val full = withContext(Dispatchers.IO) { dao.getNote(note.relativePath) }
                ?: return@launch
            val fileName = note.relativePath.substringAfterLast("/")
            val cleanFolder = folder.trim('/')
            val newPath = if (cleanFolder.isEmpty()) fileName
                else "$cleanFolder/$fileName"
            if (newPath == note.relativePath) return@launch
            val exists = withContext(Dispatchers.IO) { dao.getNote(newPath) }
            if (exists != null) {
                uiHelper.makeToast("A note with that name already exists there")
                return@launch
            }
            storageManager.updateNote(
                new = Note.new(
                    relativePath = newPath,
                    content = full.content,
                    lastModifiedTimeMillis = full.lastModifiedTimeMillis,
                    id = full.id,
                ),
                previous = full,
            )
            val pins = prefs.pinnedPaths.get()
            if (note.relativePath in pins) {
                prefs.pinnedPaths.update(pins - note.relativePath + newPath)
            }
        }
    }

    fun deleteNote(note: Note) {
        CoroutineScope(Dispatchers.IO).launch {
            storageManager.deleteNote(note)
        }
    }

    fun deleteFolder(noteFolder: NoteFolder) {
        CoroutineScope(Dispatchers.IO).launch {
            storageManager.deleteNoteFolder(noteFolder)
        }
    }


    fun defaultNewNote(): Note {

        val defaultName = query.value.let {
            if (NameValidation.check(it)) {
                it
            } else ""
        }

        val defaultExtension = FileExtension.match(prefs.defaultExtension.getBlocking())
        val defaultFullName = "$defaultName.${defaultExtension.text}"

        val currentNoteFolderRelativePath = currentNoteFolderRelativePath.value

        val parent = if (currentNoteFolderRelativePath == "") {
            prefs.defaultPathForNewNote.getBlocking()
        } else currentNoteFolderRelativePath

        return Note.new(
            relativePath = "$parent/$defaultFullName",
        )
    }


    /**
     * The text field updates [query] on every keystroke, but rebuilding the
     * pager and running the FTS query per character is what made typing in
     * the search bar lag. Clearing the query applies immediately.
     */
    @OptIn(FlowPreview::class)
    private val debouncedQuery = query
        .debounce { if (it.isEmpty()) Duration.ZERO else 250.milliseconds }
        .distinctUntilChanged()

    private data class GridParams(
        val folder: String,
        val sortOrder: io.github.wiiznokes.gitnote.ui.model.SortOrder,
        val query: String,
        val tag: String?,
        val showFullNoteHeight: Boolean,
        val pinnedPaths: List<String>,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val gridNotes = combine(
        combine(
            currentNoteFolderRelativePath,
            prefs.sortOrder.getFlow(),
            debouncedQuery,
            selectedTag,
            prefs.showFullNoteHeight.getFlow(),
        ) { folder, sortOrder, query, tag, showFullNoteHeight ->
            GridParams(folder, sortOrder, query, tag, showFullNoteHeight, emptyList())
        },
        prefs.pinnedPaths.getFlow(),
    ) { params, pinned ->
        params.copy(pinnedPaths = pinned.toList())
    }.flatMapLatest { params ->
        // typing `#tag` in the search box filters by that tag too
        val searchTag = tagFromSearchQuery(params.query)
        val effectiveTag = params.tag ?: searchTag
        val effectiveQuery = if (searchTag != null && params.tag == null) {
            ""
        } else {
            params.query
        }

        // full-height cards render the whole note; capped cards (and the
        // list) only need the preview the query cuts in SQL
        val previewLimit = if (params.showFullNoteHeight) {
            null
        } else {
            GRID_NOTE_PREVIEW_CHARS
        }
        Pager(
            config = PagingConfig(
                pageSize = 30,
                initialLoadSize = 30,
                prefetchDistance = 20,
                maxSize = 240,
                // placeholder rows have no height in the staggered grid:
                // a fast fling into unloaded pages collapsed and re-laid
                // out the whole grid instead of simply loading more
                enablePlaceholders = false,
            ),
            pagingSourceFactory = {
                when {
                    effectiveTag != null -> dao.gridNotesByTag(
                        effectiveTag,
                        params.sortOrder,
                        effectiveQuery,
                        previewLimit,
                        params.pinnedPaths,
                    )
                    effectiveQuery.isEmpty() -> dao.gridNotes(
                        params.folder,
                        params.sortOrder,
                        previewLimit,
                        params.pinnedPaths,
                    )
                    else -> dao.gridNotesWithQuery(
                        params.folder,
                        params.sortOrder,
                        effectiveQuery,
                        previewLimit,
                        params.pinnedPaths,
                    )
                }
            }
        ).flow.cachedIn(viewModelScope)
    }.stateIn(
        // Lazily, not WhileSubscribed: dropping the loaded pages after a
        // few seconds in the editor meant the restored scroll index pointed
        // past the first page on return and the list clamped back to the
        // top. maxSize bounds what is retained.
        viewModelScope, SharingStarted.Lazily, PagingData.empty()
    )

    // todo: use pager
    @OptIn(ExperimentalCoroutinesApi::class)
    val drawerFolders = combine(
        currentNoteFolderRelativePath,
        prefs.sortOrderFolder.getFlow(),
    ) { currentNoteFolderRelativePath, sortOrder ->
        Pair(currentNoteFolderRelativePath, sortOrder)
    }.flatMapLatest { pair ->
        val (currentNoteFolderRelativePath, sortOrder) = pair
        dao.drawerFolders(currentNoteFolderRelativePath, sortOrder)
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    fun reloadDatabase() {
        CoroutineScope(Dispatchers.IO).launch {
            val res = storageManager.updateDatabase(force = true)
            res.onFailure {
                uiHelper.makeToast("$it")
            }
        }
    }
}
