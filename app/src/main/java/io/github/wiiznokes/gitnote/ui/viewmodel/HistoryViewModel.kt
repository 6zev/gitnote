package io.github.wiiznokes.gitnote.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.manager.StorageManager
import io.github.wiiznokes.gitnote.manager.SyncState
import io.github.wiiznokes.gitnote.ui.model.ConflictSide
import io.github.wiiznokes.gitnote.ui.model.DeletedNoteEntry
import io.github.wiiznokes.gitnote.ui.model.NoteHistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HistoryViewModel : ViewModel() {

    private val storageManager: StorageManager = MyApp.appModule.storageManager
    private val uiHelper = MyApp.appModule.uiHelper

    private val _history = MutableStateFlow<List<NoteHistoryEntry>?>(null)
    val history: StateFlow<List<NoteHistoryEntry>?> = _history.asStateFlow()

    private val _deleted = MutableStateFlow<List<DeletedNoteEntry>?>(null)
    val deleted: StateFlow<List<DeletedNoteEntry>?> = _deleted.asStateFlow()

    val syncState: StateFlow<SyncState> = storageManager.syncState

    private fun toastError(result: Result<*>) {
        result.onFailure { uiHelper.makeToast(it.message) }
    }

    fun loadHistory(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _history.value = storageManager.fileHistory(path)
                .onFailure { uiHelper.makeToast(it.message) }
                .getOrDefault(emptyList())
        }
    }

    fun loadDeleted() {
        viewModelScope.launch(Dispatchers.IO) {
            _deleted.value = storageManager.deletedNotes()
                .onFailure { uiHelper.makeToast(it.message) }
                .getOrDefault(emptyList())
        }
    }

    suspend fun contentAt(oid: String, path: String): String? =
        withContext(Dispatchers.IO) {
            storageManager.fileContentAt(oid, path).getOrNull()
        }

    suspend fun currentContent(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val file = File(storageManager.prefs.repoPath(), path)
            if (file.exists()) file.readText() else null
        } catch (_: Exception) {
            null
        }
    }

    fun restoreVersion(
        path: String,
        entry: NoteHistoryEntry,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = storageManager.restoreNoteVersion(path, entry.oid, entry.path)
            toastError(result)
            if (result.isSuccess) withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun restoreDeleted(entry: DeletedNoteEntry, onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = storageManager.restoreDeletedNote(entry)
            toastError(result)
            if (result.isSuccess) {
                loadDeleted()
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    /* conflicts */

    fun refreshConflicts() {
        viewModelScope.launch(Dispatchers.IO) {
            storageManager.refreshConflictState()
        }
    }

    suspend fun conflictSide(path: String, side: ConflictSide): String? =
        withContext(Dispatchers.IO) {
            storageManager.conflictSide(path, side).getOrNull()
        }

    fun resolve(path: String, content: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            toastError(storageManager.resolveConflict(path, content))
        }
    }

    fun resolveKeepBoth(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            toastError(storageManager.resolveConflictKeepBoth(path))
        }
    }

    fun completeMerge(onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = storageManager.completeMergeAndPush()
            toastError(result)
            if (result.isSuccess) withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun abortMerge(onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = storageManager.abortMerge()
            toastError(result)
            if (result.isSuccess) withContext(Dispatchers.Main) { onDone() }
        }
    }
}
