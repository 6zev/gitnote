package io.github.wiiznokes.gitnote.ui.viewmodel.edit

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.helper.NameValidation
import io.github.wiiznokes.gitnote.helper.NoteSaver
import io.github.wiiznokes.gitnote.helper.UiHelper
import io.github.wiiznokes.gitnote.manager.StorageManager
import io.github.wiiznokes.gitnote.manager.isExtensionSupportedCached
import io.github.wiiznokes.gitnote.manager.replaceAllMatches
import io.github.wiiznokes.gitnote.ui.destination.EditParams
import io.github.wiiznokes.gitnote.ui.model.EditType
import io.github.wiiznokes.gitnote.ui.model.FileExtension
import io.github.wiiznokes.gitnote.ui.viewmodel.viewModelFactory
import io.github.wiiznokes.gitnote.utils.endsWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.DataFormatException
import kotlin.Result.Companion.failure
import kotlin.Result.Companion.success
import kotlin.math.absoluteValue

data class History(
    val index: Int,
    val size: Int,
)

enum class EditExceptionType {
    NoteAlreadyExist,
}

class EditException(
    val type: EditExceptionType,
) : Exception(type.name)

private const val TAG = "TextVM"

open class TextVM() : ViewModel() {

    lateinit var editType: EditType
        private set

    lateinit var previousNote: Note
        private set

    lateinit var name: MutableState<TextFieldValue>

    private val _content = mutableStateOf(TextFieldValue())
    val content: State<TextFieldValue> get() = _content

    /**
     * The caret/selection most recently reported by the text field.
     *
     * Kept in its own state for formatting, insert-at-cursor and the
     * wikilink autocomplete, and mirrored into [content] on every
     * selection-only change: the field is controlled by [content], so a
     * selection that is not written back into the value is reset by
     * Compose to the value's (collapsed) selection — a long press then
     * shows the magnifier and a Paste/Select-all toolbar, but nothing
     * stays selected and there is no Copy. What must never be written
     * back is the field's own copy of the text (see
     * [handleSelectionOnlyChange]).
     */
    private val _selection = mutableStateOf(TextRange(0))
    val selection: State<TextRange> get() = _selection

    private var composition: TextRange? = null

    /**
     * Whether the text differs from the saved note. Tracked as a flag
     * instead of comparing the full text on every back/save/lock check
     * (O(note size), noticeable on a 2 MB note). Undoing back to the
     * initial history entry clears it again: that entry holds the exact
     * saved [String] instance, so identity is enough.
     */
    private var textDirty: Boolean = false
    private var savedText: String = ""

    /**
     * The text the field itself last reported. After a transformation (the
     * markdown smart editor rewriting a list prefix, for example) the field
     * can briefly report a selection against its pre-transformation copy;
     * comparing only against [content] would mistake that for an edit and
     * rewrite the note under the user's finger.
     */
    private var lastFieldText: String = ""

    /** Current text with the live selection, for actions acting on it. */
    fun currentValue(): TextFieldValue = _content.value.copy(
        selection = _selection.value,
        composition = composition,
    )

    /**
     * The extension of the note. It is shown in the title field (`name.txt`) so
     * that it can be changed as fast as the name: the file is renamed on save.
     */
    private val _extension = mutableStateOf<FileExtension>(FileExtension.Txt())
    val extension: State<FileExtension> get() = _extension

    /** What the title field displays: `name.extension` */
    private val _title = mutableStateOf(TextFieldValue(""))
    val title: State<TextFieldValue> get() = _title

    private fun syncTitle() {
        val text = "${name.value.text}.${_extension.value.text}"
        // the caret goes after the name (not after the extension): renaming the
        // note is more common than changing its extension
        _title.value = TextFieldValue(text, selection = TextRange(name.value.text.length))
    }

    /**
     * The user edits `name.extension` in one field: everything before the last
     * dot is the name, everything after is the extension (which is written back
     * on the file when the note is saved).
     */
    fun onTitleChange(v: TextFieldValue) {
        _title.value = v

        val text = v.text
        val dot = text.lastIndexOf('.')

        if (dot > 0) {
            name.value = TextFieldValue(text.substring(0, dot))
            val extension = text.substring(dot + 1)
            if (extension.isNotEmpty()) {
                _extension.value = FileExtension.match(extension)
            }
        } else {
            name.value = TextFieldValue(text)
        }
    }

    private data class HistoryItem(
        val v: TextFieldValue,
        val flagDoNotRemove: Boolean = false,
    )

    private val history = mutableListOf<HistoryItem>()

    private val _historyManager: MutableStateFlow<History> =
        MutableStateFlow(History(index = 0, size = 1))
    val historyManager: StateFlow<History>
        get() = _historyManager.asStateFlow()


    var shouldSaveWhenQuitting: Boolean = true

    val shouldForceNotReadOnlyMode: MutableState<Boolean> = mutableStateOf(false)

    constructor(editType: EditType, previousNote: Note) : this() {

        shouldForceNotReadOnlyMode.value = editType == EditType.Create

        this.editType = editType
        this.previousNote = previousNote

        this.name = previousNote.nameWithoutExtension().let {
            mutableStateOf(TextFieldValue(it, selection = TextRange(it.length)))
        }
        _extension.value = previousNote.fileExtension()
        syncTitle()

        val textFieldValue = TextFieldValue(
            previousNote.content,
            selection = TextRange(0)
        )

        _content.value = textFieldValue
        lastFieldText = textFieldValue.text
        savedText = previousNote.content
        textDirty = textFieldValue.text != savedText
        history.add(HistoryItem(textFieldValue))

        Log.d(TAG, "init: ${previousNote.relativePath}, $editType")
    }

    constructor(
        editType: EditType,
        previousNote: Note,
        name: String,
        content: String,
    ) : this() {

        shouldForceNotReadOnlyMode.value = editType == EditType.Create

        this.editType = editType
        this.previousNote = previousNote
        this.name = mutableStateOf(TextFieldValue(name, selection = TextRange(name.length)))
        _extension.value = previousNote.fileExtension()
        syncTitle()
        val textFieldValue = TextFieldValue(
            content,
            selection = TextRange(0)
        )

        _content.value = textFieldValue
        lastFieldText = textFieldValue.text
        savedText = previousNote.content
        textDirty = textFieldValue.text != savedText
        history.add(HistoryItem(textFieldValue))

        Log.d(TAG, "init saved: ${previousNote.relativePath}, $editType")
    }

    enum class IsSimilarResult {
        Yes,
        No,
        FlagDoNotRemove
    }

    // https://medium.com/androiddevelopers/effective-state-management-for-textfield-in-compose-d6e5b070fbe5
    // even if we are not doing anything async, sometime, when we long press enter for example,
    // the value v will not be the last one set by `content.value`. This will instead by an internal copy
    // of the TextField implementation (see article for more info)
    // todo: report this to google

    // another bug if when we long press the delete key and we pass in the delete padding feature,
    // we stop receiving `onValueChange` call. This seems unrelated to the issue above, e.i, idt it's a race
    // condition
    // todo: report this to google
    open fun onValueChange(v: TextFieldValue) {
        if (handleSelectionOnlyChange(v)) return
        applyTextChange(v)
    }

    /**
     * Record a change that only moved the caret/selection. Returns true
     * when [v] was such a change.
     *
     * Only the selection is taken from [v], clamped onto the current text,
     * and written back into [content] with `copy` so the controlled field
     * keeps it (see [selection]). The text of [v] itself is never adopted:
     * it can be the field's older internal copy, and taking it as an edit
     * rewrote the note and threw the caret to the end of a long note.
     *
     * The text is compared against both the current note and the last text
     * the field itself reported: after a transformation (the markdown
     * smart editor rewriting a list prefix) the field can report a
     * long-press selection against its pre-transformation copy, which is
     * still selection-only, not an edit. Length first: typing/deleting
     * changes it, so the full-text comparison (O(note size) per keystroke)
     * is usually skipped.
     */
    protected fun handleSelectionOnlyChange(v: TextFieldValue): Boolean {
        val current = _content.value
        // identity first: the field usually reports the very String we
        // gave it, and a full-text == per caret move is O(note size)
        val sameAsCurrent = v.text === current.text ||
            (v.text.length == current.text.length && v.text == current.text)
        val sameAsField = v.text === lastFieldText ||
            (v.text.length == lastFieldText.length && v.text == lastFieldText)
        if (!sameAsCurrent && !sameAsField) return false

        lastFieldText = v.text
        _selection.value = TextRange(
            start = v.selection.start.coerceIn(0, current.text.length),
            end = v.selection.end.coerceIn(0, current.text.length),
        )
        composition = if (sameAsCurrent) v.composition else null
        if (current.selection != _selection.value || current.composition != composition) {
            _content.value = current.copy(
                selection = _selection.value,
                composition = composition,
            )
        }

        // undoing back to this point should land where the user left the
        // caret, not where the text was first loaded
        val index = historyManager.value.index
        if (index in history.indices &&
            (history[index].v.text === current.text || history[index].v.text == current.text)
        ) {
            history[index] = history[index].copy(v = currentValue())
        }
        return true
    }

    /** Apply a real text change: typing, a toolbar action, an insert. */
    protected fun applyTextChange(v: TextFieldValue) {
        lastFieldText = v.text
        _selection.value = v.selection
        composition = v.composition
        // TextFieldValue is immutable: no defensive copy needed, and on a
        // large note every copy is another full-text snapshot for the GC
        _content.value = v
        textDirty = v.text !== savedText

        val historyManager = historyManager.value

        var i = (history.size - 1) - historyManager.index
        while (i > 0) {
            history.removeAt(history.lastIndex)
            i--
        }

        fun isSimilar(v1: HistoryItem, v2: HistoryItem, firstPass: Boolean): IsSimilarResult {

            if (v2.flagDoNotRemove) {
                return IsSimilarResult.No
            }

            if (firstPass) {
                if ((v2.v.selection.start - v1.v.selection.start).absoluteValue > 1
                    || (v2.v.selection.end - v1.v.selection.end).absoluteValue > 1
                ) {
                    return IsSimilarResult.FlagDoNotRemove
                }

                if (v2.v.text.endsWith(".", startIndex = v2.v.selection.max)) {
                    return IsSimilarResult.No
                }

                if (!v2.v.text.endsWith(
                        ". ",
                        startIndex = v2.v.selection.max
                    ) && v2.v.text.endsWith(" ", startIndex = v2.v.selection.max)
                ) {
                    return IsSimilarResult.No
                }

                if (v2.v.text.endsWith("-", startIndex = v2.v.selection.max)) {
                    return IsSimilarResult.No
                }
            }

            if (v2.v.text.endsWith("\n", startIndex = v2.v.selection.max)) {
                return IsSimilarResult.No
            }
            if ((v2.v.text.length - v1.v.text.length).absoluteValue >= 10) {
                return IsSimilarResult.No
            }

            return IsSimilarResult.Yes
        }

        history.add(HistoryItem(v))

        fun cleanHistory() {

            // we don't want to remove the last and first index of the history
            // [_,a,ab] -> the size is 3, "a" will be removed
            if (history.size < 3) return

            val secondLast = history.size - 2
            val last = history.size - 1

            when (isSimilar(history[secondLast], history[last], true)) {
                IsSimilarResult.Yes -> {
                    if (isSimilar(
                            history[secondLast - 1],
                            history[secondLast],
                            false
                        ) == IsSimilarResult.Yes
                    ) {
                        history.removeAt(secondLast)
                    }
                }

                IsSimilarResult.No -> {}
                IsSimilarResult.FlagDoNotRemove -> {
                    history[last] = history[last].copy(flagDoNotRemove = true)
                }
            }
        }

        cleanHistory()

        // bound the retained snapshots (see HistoryCap.kt)
        val drop = historyEntriesToDrop(history.map { it.v.text.length })
        repeat(drop) { history.removeAt(1) }

        _historyManager.value = History(
            size = history.size,
            index = history.size - 1
        )
    }


    /** Insert [text] at the cursor (replacing the selection), undoable. */
    fun insertAtCursor(text: String) {
        val current = _content.value
        val start = _selection.value.min.coerceIn(0, current.text.length)
        val end = _selection.value.max.coerceIn(start, current.text.length)
        val newText = current.text.replaceRange(start, end, text)
        applyTextChange(
            TextFieldValue(
                text = newText,
                selection = TextRange(start + text.length),
            )
        )
    }

    /** Replace [start]..[end] with [text], cursor after it, undoable. */
    fun replaceRange(start: Int, end: Int, text: String) {
        val current = _content.value
        val safeStart = start.coerceIn(0, current.text.length)
        val safeEnd = end.coerceIn(safeStart, current.text.length)
        applyTextChange(
            TextFieldValue(
                text = current.text.replaceRange(safeStart, safeEnd, text),
                selection = TextRange(safeStart + text.length),
            )
        )
    }

    /**
     * Move the caret/selection programmatically (find jump, outline jump,
     * fast-scroll drag). Written back into [content] like a field-reported
     * selection, so the controlled field keeps it and brings it into view.
     */
    fun setSelection(range: TextRange) {
        val current = _content.value
        val clamped = TextRange(
            start = range.start.coerceIn(0, current.text.length),
            end = range.end.coerceIn(0, current.text.length),
        )
        _selection.value = clamped
        composition = null
        if (current.selection != clamped || current.composition != null) {
            _content.value = current.copy(selection = clamped, composition = null)
        }
        val index = historyManager.value.index
        if (index in history.indices &&
            (history[index].v.text === current.text || history[index].v.text == current.text)
        ) {
            history[index] = history[index].copy(v = currentValue())
        }
    }

    /**
     * Replace every occurrence as a single undo step. The scan/rebuild
     * runs on a background dispatcher (a short query in a huge note is
     * unbounded work for the main thread); the result is applied only
     * if the text did not change while computing, so a stale result can
     * never overwrite newer edits. [onDone] receives the count (0 when
     * nothing matched or the text moved on).
     */
    fun replaceAll(
        query: String,
        replacement: String,
        caseSensitive: Boolean,
        onDone: (Int) -> Unit,
    ) {
        val snapshot = _content.value.text
        viewModelScope.launch {
            val (newText, count) = withContext(Dispatchers.Default) {
                replaceAllMatches(snapshot, query, replacement, caseSensitive)
            }
            if (count == 0 || _content.value.text != snapshot) {
                onDone(0)
                return@launch
            }
            val caret = _selection.value.start.coerceIn(0, newText.length)
            applyTextChange(
                TextFieldValue(text = newText, selection = TextRange(caret))
            )
            onDone(count)
        }
    }

    fun undo() {
        val historyManager = historyManager.value
        _historyManager.value = History(
            size = historyManager.size,
            index = historyManager.index - 1
        )
        restoreHistoryValue(history[historyManager.index - 1].v)
    }

    fun redo() {
        val historyManager = historyManager.value
        _historyManager.value = History(
            size = historyManager.size,
            index = historyManager.index + 1
        )
        restoreHistoryValue(history[historyManager.index + 1].v)
    }

    private fun restoreHistoryValue(v: TextFieldValue) {
        lastFieldText = v.text
        _selection.value = v.selection
        composition = v.composition
        _content.value = v
        textDirty = v.text !== savedText
    }

    fun setReadOnlyMode(value: Boolean) {
        shouldForceNotReadOnlyMode.value = false

        // Locking a markdown note swaps the editor for the preview and
        // unlocking recreates it: carry the live selection into the value
        // the recreated field starts from, otherwise it resumes from the
        // selection of the last text change (usually the end of the note)
        // and scrolls there instead of staying where the user was reading.
        if (_content.value.selection != _selection.value) {
            _content.value = currentValue()
        }

        viewModelScope.launch {
            prefs.isReadOnlyModeActive.update(value)
        }
    }

    private val storageManager: StorageManager = MyApp.appModule.storageManager
    private val uiHelper: UiHelper = MyApp.appModule.uiHelper
    val prefs = MyApp.appModule.appPreferences

    fun save(onSuccess: () -> Unit = {}) {

        if (isPreviousNoteTheSame()) {
            Log.d(TAG, "No modification")
            onSuccess()
            return
        }

        when (editType) {
            EditType.Create -> create(
                parentPath = previousNote.parentFolderPath(),
                name = name.value.text,
                fileExtension = _extension.value,
                content = content.value.text,
                id = previousNote.id
            ).onSuccess {
                editType = EditType.Update
                previousNote = it
                savedText = content.value.text
                textDirty = false
                onSuccess()
            }

            EditType.Update -> update(
                previousNote = previousNote,
                parentPath = previousNote.parentFolderPath(),
                name = name.value.text,
                fileExtension = _extension.value,
                content = content.value.text,
            ).onSuccess {
                previousNote = it
                savedText = content.value.text
                textDirty = false
                onSuccess()
            }
        }
    }

    /** Return early to not block the ui thread.
     * This is a best effort to catch problem
     */
    private fun update(
        previousNote: Note,
        parentPath: String,
        name: String,
        fileExtension: FileExtension,
        content: String,
    ): Result<Note> {


        val name = NameValidation.removeEndingWhiteSpace(name)

        if (!NameValidation.check(name)) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_invalid_name))
            return failure(DataFormatException("name invalid: $name"))
        }

        if (!NameValidation.check(fileExtension.text)
            || !isExtensionSupportedCached(fileExtension.text)
        ) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_invalid_extension))
            return failure(DataFormatException("extension invalid: $name"))
        }

        val relativePath = "$parentPath/$name.${fileExtension.text}"

        val newNote = Note.new(
            relativePath = relativePath,
            content = content,
        )

        prefs.repoPathBlocking().let { repoPath ->
            val previousFile = previousNote.toFileFs(repoPath)
            if (!previousFile.exist()) {
                Log.w(TAG, "previous file ${previousFile.path} does not exist")
            }

            val newFile = newNote.toFileFs(repoPath)
            if (newFile.path != previousFile.path) {
                if (newFile.exist()) {
                    uiHelper.makeToast(uiHelper.getString(R.string.error_file_already_exist))
                    return failure(EditException(EditExceptionType.NoteAlreadyExist))
                }
            }
        }

        CoroutineScope(Dispatchers.IO).launch {

            storageManager.updateNote(
                new = newNote,
                previous = previousNote
            ).onFailure {
                uiHelper.makeToast(it.message)
                return@launch
            }

        }
        return success(newNote)
    }

    /** Return early to note block the ui thread.
     * This is a best effort to catch problem
     */
    private fun create(
        parentPath: String,
        name: String,
        fileExtension: FileExtension,
        content: String,
        id: Int
    ): Result<Note> {

        val name = NameValidation.removeEndingWhiteSpace(name)

        if (!NameValidation.check(name)) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_invalid_name))
            return failure(DataFormatException("name invalid: $name"))
        }

        if (!NameValidation.check(fileExtension.text)
            || !isExtensionSupportedCached(fileExtension.text)
        ) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_invalid_extension))
            return failure(DataFormatException("extension invalid: $name"))
        }

        val relativePath = "$parentPath/$name.${fileExtension.text}"

        val note = Note.new(
            relativePath = relativePath,
            content = content,
            id = id,
        )

        if (note.toFileFs(prefs.repoPathBlocking()).exist()) {
            uiHelper.makeToast(uiHelper.getString(R.string.error_file_already_exist))
            return failure(EditException(EditExceptionType.NoteAlreadyExist))
        }

        CoroutineScope(Dispatchers.IO).launch {
            storageManager.createNote(note).onFailure {
                uiHelper.makeToast(it.message)
                return@launch
            }
        }

        return success(note)
    }

    fun isPreviousNoteTheSame(): Boolean =
        !textDirty
                && previousNote.nameWithoutExtension() == NameValidation.removeEndingWhiteSpace(name.value.text)
                && previousNote.fileExtension().text == _extension.value.text

    override fun onCleared() {
        NoteSaver.save(
            shouldSave = shouldSaveWhenQuitting && !isPreviousNoteTheSame(),
            name = name.value.text,
            content = content.value.text,
            previousNote = previousNote,
            editType = editType
        )
    }
}


@Composable
fun newEditViewModel(editParams: EditParams): TextVM {

    return when (editParams) {
        is EditParams.Idle -> viewModel<TextVM>(
            factory = viewModelFactory {
                TextVM(editParams.editType, editParams.note)
            }
        )

        is EditParams.Saved -> {
            viewModel<TextVM>(
                factory = viewModelFactory {
                    TextVM(
                        editType = editParams.editType,
                        previousNote = editParams.note,
                        name = editParams.name,
                        content = editParams.content,
                    )
                }
            )
        }
    }
}

