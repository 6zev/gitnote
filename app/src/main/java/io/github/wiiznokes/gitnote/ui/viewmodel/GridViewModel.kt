package io.github.wiiznokes.gitnote.ui.viewmodel

import android.util.Log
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
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.data.room.NoteFolder
import io.github.wiiznokes.gitnote.data.room.RepoDatabase
import io.github.wiiznokes.gitnote.helper.NameValidation
import io.github.wiiznokes.gitnote.manager.StorageManager
import io.github.wiiznokes.gitnote.manager.normalizeTag
import io.github.wiiznokes.gitnote.manager.tagFromSearchQuery
import io.github.wiiznokes.gitnote.ui.model.FileExtension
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
        CoroutineScope(Dispatchers.IO), SharingStarted.WhileSubscribed(5000), emptyList()
    )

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


    init {
        Log.d(TAG, "init")
    }

    suspend fun refreshSelectedNotes() {
        selectedNotes.value.filter { selectedNote ->
            dao.isNoteExist(selectedNote.relativePath)
        }.let { newSelectedNotes ->
            _selectedNotes.emit(newSelectedNotes)
        }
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
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val gridNotes = combine(
        currentNoteFolderRelativePath,
        prefs.sortOrder.getFlow(),
        debouncedQuery,
        selectedTag,
    ) { folder, sortOrder, query, tag ->
        GridParams(folder, sortOrder, query, tag)
    }.flatMapLatest { params ->
        // typing `#tag` in the search box filters by that tag too
        val searchTag = tagFromSearchQuery(params.query)
        val effectiveTag = params.tag ?: searchTag
        val effectiveQuery = if (searchTag != null && params.tag == null) {
            ""
        } else {
            params.query
        }

        Pager(
            // bounded: the default initialLoadSize (150) and unbounded
            // maxSize kept the full content of every loaded note in memory
            config = PagingConfig(
                pageSize = 50,
                initialLoadSize = 50,
                prefetchDistance = 25,
                maxSize = 300,
            ),
            pagingSourceFactory = {
                when {
                    effectiveTag != null -> dao.gridNotesByTag(
                        effectiveTag,
                        params.sortOrder,
                        effectiveQuery,
                    )
                    effectiveQuery.isEmpty() -> dao.gridNotes(
                        params.folder,
                        params.sortOrder,
                    )
                    else -> dao.gridNotesWithQuery(
                        params.folder,
                        params.sortOrder,
                        effectiveQuery,
                    )
                }
            }
        ).flow.cachedIn(viewModelScope)
    }.combine(selectedNotes) { gridNotes, selectedNotes ->
        val selectedIds = selectedNotes.mapTo(HashSet()) { it.id }
        gridNotes.map { gridNote ->
            val selected = gridNote.note.id in selectedIds
            // keep the same instance when nothing changed for this note
            if (selected == gridNote.selected) gridNote
            else gridNote.copy(selected = selected)
        }
    }.stateIn(
        CoroutineScope(Dispatchers.IO), SharingStarted.WhileSubscribed(5000), PagingData.empty()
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
        CoroutineScope(Dispatchers.IO), SharingStarted.WhileSubscribed(5000), emptyList()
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
