package io.github.wiiznokes.gitnote.manager

import android.util.Log
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.AppPreferences
import io.github.wiiznokes.gitnote.data.room.Indexer
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.data.room.NoteFolder
import io.github.wiiznokes.gitnote.data.room.RepoDatabase
import io.github.wiiznokes.gitnote.ui.model.ConflictSide
import io.github.wiiznokes.gitnote.ui.model.DeletedNoteEntry
import io.github.wiiznokes.gitnote.ui.model.NoteHistoryEntry
import io.github.wiiznokes.gitnote.ui.model.PullOutcome
import io.github.wiiznokes.gitnote.widget.QuickCaptureWidgetProvider
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.Result.Companion.failure
import kotlin.Result.Companion.success

private const val TAG = "StorageManager"

/**
 * A burst of edits (typing then saving, renaming, creating a few notes...) is
 * coalesced into a single commit. Nothing network related happens before this
 * delay, so saving a note never waits for the remote.
 */
private const val COMMIT_DEBOUNCE_MS = 2_500L

/**
 * Marker stored in the `databaseCommit` preference when the repository has no
 * commit yet (the pref uses an empty string as "not initialized").
 */
private const val NO_COMMIT = "no-commit"

sealed interface SyncState {

    data class Ok(val isConsumed: Boolean) : SyncState

    data class Error(val msg: String?) : SyncState

    object Pull : SyncState

    object Push : SyncState

    /**
     * A pull stopped on merge conflicts. [paths] are the files still
     * unresolved; empty means everything is resolved and the merge only
     * waits to be completed. Syncing is paused until then.
     */
    data class Conflict(val paths: List<String>) : SyncState

    fun isLoading(): Boolean {
        return this is Pull || this is Push
    }

    fun message(): String {
        return when (this) {
            is Error -> this.msg ?: "Unknow Error"
            is Ok -> "Sync done"
            Pull -> "Pulling"
            Push -> "Pushing"
            is Conflict -> "Merge conflict: ${paths.size} file(s) to resolve"
        }
    }
}

/**
 * A quick-capture request (share / daily note) arrived while a merge
 * conflict is unresolved. Nothing was written to the working tree; the
 * request was stored as a pending capture and will be replayed once the
 * merge is completed or aborted.
 */
class MergeConflictPendingException :
    Exception("merge conflict unresolved, capture kept pending")

sealed class Progress {
    data object Timestamps : Progress()

    data class GeneratingDatabase(val path: String) : Progress()
}

class StorageManager {


    val prefs: AppPreferences = MyApp.appModule.appPreferences
    private val db: RepoDatabase = MyApp.appModule.repoDatabase

    private val uiHelper = MyApp.appModule.uiHelper

    private val dao = this.db.repoDatabaseDao

    private val gitManager: GitManager = MyApp.appModule.gitManager

    /**
     * Guards the database <-> filesystem pair: every read/write of a note does
     * both, and the indexer must never run in the middle of such a pair.
     */
    private val locker = Mutex()

    /**
     * Guards the git operations that must not interleave (commit / push / pull).
     */
    private val gitLocker = Mutex()

    /** Guards read-modify-write of the pending quick-capture queue. */
    private val pendingLocker = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var commitJob: Job? = null

    @Volatile
    private var pendingCommitMessage: String? = null

    private var timestampsCache: Pair<String, HashMap<String, Long>>? = null

    private val _syncState: MutableStateFlow<SyncState> = MutableStateFlow(SyncState.Ok(true))
    val syncState: StateFlow<SyncState> = _syncState


    /* ------------------------------------------------------------------ */
    /*  syncing (network)                                                  */
    /* ------------------------------------------------------------------ */

    /**
     * Commit the pending work, then sync with the remote, then update the index.
     *
     * This is the only place doing network operations that block the caller.
     * It is called on app start (in background), on pull to refresh and after
     * a repository setup.
     */
    suspend fun updateDatabaseAndRepo(): Result<Unit> {
        flushPendingCommit()

        return locker.withLock {
            Log.d(TAG, "updateDatabaseAndRepo")

            // A merge is waiting for resolution: committing or pulling now
            // would commit conflict markers / stack another merge on top.
            val (mergeInProgress, conflictPaths) =
                gitManager.mergeState().getOrDefault(false to emptyList())
            if (mergeInProgress) {
                _syncState.emit(SyncState.Conflict(conflictPaths))
                return@withLock success(Unit)
            }

            val cred = prefs.cred()
            val remoteUrl = prefs.remoteUrl.get()
            val author = prefs.gitAuthor()
            var isError = false

            // The pending commit message is lost when the process dies: make sure
            // the worktree is clean before touching the remote, otherwise a note
            // written in a previous session could block the pull.
            gitManager.commitAll(author, "gitnote auto commit before sync").onFailure { err ->
                err.message?.let { Log.e(TAG, it) }
                _syncState.emit(SyncState.Error(err.message))
                return@withLock failure(err)
            }

            if (remoteUrl.isNotEmpty()) {
                _syncState.emit(SyncState.Pull)
                gitManager.pull(cred, author)
                    .onSuccess { outcome ->
                        if (outcome is PullOutcome.Conflict) {
                            // Do not index (the working tree holds conflict
                            // markers) and do not push: resolution first.
                            _syncState.emit(SyncState.Conflict(outcome.paths))
                            return@withLock success(Unit)
                        }
                    }
                    .onFailure { err ->
                        isError = true
                        err.message?.let { Log.e(TAG, it) }
                        _syncState.emit(SyncState.Error(err.message))
                    }
            }

            indexLocked(force = false).onFailure { err ->
                err.message?.let { Log.e(TAG, it) }
                _syncState.emit(SyncState.Error(err.message))
                return@withLock failure(err)
            }

            if (remoteUrl.isNotEmpty()) {
                _syncState.emit(SyncState.Push)
                gitManager.push(cred).onFailure { err ->
                    isError = true
                    err.message?.let { Log.e(TAG, it) }
                    _syncState.emit(SyncState.Error(err.message))
                }
            }

            if (!isError)
                _syncState.emit(SyncState.Ok(false))

            success(Unit)
        }
    }

    /**
     * Update the database with the last files available on the fs, and with the
     * head commit of the repo.
     *
     * /!\ Warning there can be pending files added to the database that are not
     * committed to the repo yet. The caller must ensure that all files has been
     * committed to keep the database in sync with the remote repo.
     */
    suspend fun updateDatabase(
        force: Boolean = false,
        progressCb: ((Progress) -> Unit)? = null
    ): Result<Unit> = locker.withLock {
        indexLocked(force, progressCb)
    }

    private suspend fun indexLocked(
        force: Boolean,
        progressCb: ((Progress) -> Unit)? = null
    ): Result<Unit> {

        // Never index a conflicted working tree: the files contain conflict
        // markers, the database must keep showing the pre-pull content.
        if (gitManager.mergeState().getOrNull()?.first == true) {
            refreshConflictState()
            return success(Unit)
        }

        val fsCommit = gitManager.lastCommit()
        val fsCommitMarker = fsCommit.ifEmpty { NO_COMMIT }
        val databaseCommit = prefs.databaseCommit.get()
        val isIndexEmpty = databaseCommit.isEmpty()

        if (!force && !isIndexEmpty && fsCommitMarker == databaseCommit) {
            Log.d(TAG, "last commit is already loaded in database ($fsCommit)")
            return success(Unit)
        }

        val repoPath = prefs.repoPath()
        Log.d(TAG, "indexing $repoPath (force=$force, full=$isIndexEmpty)")

        progressCb?.invoke(Progress.Timestamps)
        val timestamps = getTimestamps(fsCommit)

        if (force || isIndexEmpty) {
            dao.clearAndInit(repoPath, timestamps, progressCb)
        } else {
            // only the files that changed are read again
            Indexer.incremental(dao, repoPath, timestamps, progressCb)
        }

        prefs.databaseCommit.update(fsCommitMarker)

        // the most recent note may have changed with the pull
        QuickCaptureWidgetProvider.requestUpdate(MyApp.appModule.context)

        return success(Unit)
    }

    /**
     * Reading the timestamps of every commit is a full revwalk, so it is cached
     * per commit: the same commit always gives the same result.
     */
    private suspend fun getTimestamps(commit: String): HashMap<String, Long> {
        timestampsCache?.let { (cachedCommit, cachedTimestamps) ->
            if (cachedCommit == commit) {
                return cachedTimestamps
            }
        }

        val timestamps = gitManager.getTimestamps().getOrThrow()
        timestampsCache = commit to timestamps
        return timestamps
    }

    /* ------------------------------------------------------------------ */
    /*  writing notes (no network)                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Best effort
     */
    suspend fun updateNote(new: Note, previous: Note): Result<Unit> = update(
        commitMessage = "gitnote modified ${previous.relativePath}"
    ) {
        dao.removeNoteIndexed(previous)

        val rootPath = prefs.repoPath()
        val previousFile = previous.toFileFs(rootPath)

        previousFile.delete().onFailure {
            val message =
                uiHelper.getString(R.string.error_delete_file, previousFile.path, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }

        val newFile = new.toFileFs(rootPath)
        newFile.create().onFailure {
            val message = uiHelper.getString(R.string.error_create_file, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }

        newFile.write(new.content).onFailure {
            val message = uiHelper.getString(R.string.error_write_file, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }

        // the grid resolves the notes of a folder through the folder tree, so
        // every ancestor folder of the new path must exist in the database
        dao.ensureNoteFoldersFor(listOf(new.relativePath))
        dao.insertNoteIndexed(new.withFsMetadata(rootPath))

        success(Unit)
    }

    /**
     * Best effort
     */
    suspend fun createNote(note: Note): Result<Unit> = update(
        commitMessage = "gitnote created ${note.relativePath}"
    ) {
        val rootPath = prefs.repoPath()
        val file = note.toFileFs(rootPath)

        file.create().onFailure {
            val message = uiHelper.getString(R.string.error_create_file, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }
        file.write(note.content).onFailure {
            val message = uiHelper.getString(R.string.error_write_file, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }

        dao.ensureNoteFoldersFor(listOf(note.relativePath))
        dao.insertNoteIndexed(note.withFsMetadata(rootPath))

        success(Unit)
    }


    suspend fun deleteNote(note: Note): Result<Unit> = update(
        commitMessage = "gitnote deleted ${note.relativePath}"
    ) {
        dao.removeNoteIndexed(note)

        val file = note.toFileFs(prefs.repoPath())
        file.delete().onFailure {
            val message = uiHelper.getString(R.string.error_delete_file, file.path, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }
        success(Unit)
    }

    suspend fun deleteNotes(notes: List<Note>): Result<Unit> = update(
        commitMessage = "gitnote deleted ${notes.size} notes"
    ) {
        // optimization because we only see the db state on screen
        notes.forEach { note ->
            dao.removeNoteIndexed(note)
        }

        val repoPath = prefs.repoPath()
        notes.forEach { note ->

            Log.d(TAG, "deleting $note")
            val file = note.toFileFs(repoPath)

            file.delete().onFailure {
                val message =
                    uiHelper.getString(R.string.error_delete_file, file.path, it.message)
                Log.e(TAG, message)
                uiHelper.makeToast(message)
            }
        }
        success(Unit)
    }

    suspend fun createNoteFolder(noteFolder: NoteFolder): Result<Unit> = update(
        commitMessage = "gitnote created folder ${noteFolder.relativePath}"
    ) {
        dao.insertNoteFolder(noteFolder)

        val folder = noteFolder.toFolderFs(prefs.repoPath())
        folder.create().onFailure {
            val message = uiHelper.getString(R.string.error_create_folder, it.message)
            Log.e(TAG, message)
            uiHelper.makeToast(message)
        }

        success(Unit)
    }

    suspend fun deleteNoteFolder(noteFolder: NoteFolder): Result<Unit> = update(
        commitMessage = "gitnote deleted folder ${noteFolder.relativePath}"
    ) {
        dao.deleteNoteFolder(noteFolder)

        val folder = noteFolder.toFolderFs(prefs.repoPath())
        folder.delete().onFailure {
            val msg = uiHelper.getString(R.string.error_delete_folder, it.message)
            Log.e(TAG, msg)
            uiHelper.makeToast(msg)
        }

        success(Unit)
    }

    suspend fun closeRepo() {
        flushPendingCommit()

        locker.withLock {
            prefs.closeRepo()
            gitManager.closeRepo()
            dao.clearDatabase()
        }
    }

    /* ------------------------------------------------------------------ */
    /*  commit pipeline                                                    */
    /* ------------------------------------------------------------------ */

    /**
     * Every mutation runs [f] (database + fs, never the network) and schedules a
     * commit. The commit is debounced so that a burst of edits produces a single
     * git commit, and it does not block the caller.
     */
    private suspend fun <T> update(
        commitMessage: String,
        f: suspend () -> Result<T>
    ): Result<T> = locker.withLock {

        val payload = f()

        payload.onFailure { err ->
            err.message?.let { Log.e(TAG, it) }
            _syncState.emit(SyncState.Error(err.message))
        }

        if (payload.isFailure) {
            return@withLock payload
        }

        scheduleCommit(commitMessage)

        payload
    }

    private fun scheduleCommit(message: String) {
        pendingCommitMessage = message

        // every note mutation goes through here: refresh the widget's
        // "most recent note" without any polling
        QuickCaptureWidgetProvider.requestUpdate(MyApp.appModule.context)

        commitJob?.cancel()
        commitJob = scope.launch {
            delay(COMMIT_DEBOUNCE_MS)
            flushPendingCommit()
        }
    }

    /**
     * Commit the pending changes right now (if any), then push in background.
     *
     * Must be called before leaving the app, before a pull/push and when
     * closing the repository.
     */
    suspend fun flushPendingCommit(): Result<Unit> = gitLocker.withLock {

        // During a merge conflict nothing may be committed; the pending
        // edits are staged by completeMerge instead.
        if (gitManager.mergeState().getOrNull()?.first == true) {
            return@withLock success(Unit)
        }

        val message = pendingCommitMessage ?: return@withLock success(Unit)
        pendingCommitMessage = null

        val author = prefs.gitAuthor()

        gitManager.commitAll(author, message).onFailure { err ->
            err.message?.let { Log.e(TAG, it) }
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }

        // the database already reflects the working tree of this brand new
        // commit, so the commit marker can be moved forward without re-indexing
        prefs.databaseCommit.update(gitManager.lastCommit().ifEmpty { NO_COMMIT })
        timestampsCache = null

        _syncState.emit(SyncState.Ok(false))

        if (prefs.remoteUrl.get().isNotEmpty()) {
            pushInBackground()
        }

        success(Unit)
    }

    private fun pushInBackground() {
        scope.launch {
            gitLocker.withLock {
                _syncState.emit(SyncState.Push)
                gitManager.push(prefs.cred())
                    .onFailure { err ->
                        err.message?.let { Log.e(TAG, it) }
                        _syncState.emit(SyncState.Error(err.message))
                    }
                    .onSuccess {
                        _syncState.emit(SyncState.Ok(false))
                    }
            }
        }
    }

    suspend fun consumeOkSyncState() {
        _syncState.emit(SyncState.Ok(true))
    }

    /* ------------------------------------------------------------------ */
    /*  quick capture (widget / share intent / daily note)                 */
    /* ------------------------------------------------------------------ */

    suspend fun isMergeInProgress(): Boolean =
        gitManager.mergeState().getOrNull()?.first == true

    suspend fun getNote(relativePath: String): Note? = dao.getNote(relativePath)

    /** Most recent note for the widget; null when the index is empty. */
    suspend fun mostRecentNote() = dao.mostRecentNote()

    /** Draft for the "new note" widget/shortcut action, like the grid FAB. */
    suspend fun newNoteDraft(): Note {
        val parent = validateRelativeFolder(prefs.defaultPathForNewNote.get()) ?: ""
        return Note.new(relativePath = "$parent/.${defaultExtension()}")
    }

    private suspend fun defaultExtension(): String {
        val extension = prefs.defaultExtension.get().trim().trimStart('.')
        return extension.takeIf {
            it.isNotEmpty() && it.none { ch -> ch.isISOControl() || ch in "/\\?*:|\"<>`" }
        } ?: "md"
    }

    private suspend fun inboxFolder(): String =
        validateRelativeFolder(prefs.inboxFolder.get()) ?: DEFAULT_INBOX_FOLDER

    private suspend fun dailyFolder(): String =
        validateRelativeFolder(prefs.dailyFolder.get()) ?: DEFAULT_DAILY_FOLDER

    suspend fun assetsFolder(): String =
        validateRelativeFolder(prefs.assetsFolder.get()) ?: DEFAULT_ASSETS_FOLDER

    /* ------------------------------------------------------------------ */
    /*  wikilinks / backlinks / attachments                                */
    /* ------------------------------------------------------------------ */

    /** Resolve a `[[target]]` written in [sourcePath] against the index. */
    suspend fun resolveWikiLink(target: String, sourcePath: String): WikiResolution {
        val candidates = dao.notePathsByNameLower(noteNameKey(target))
        return resolveWikiTarget(target, sourcePath, candidates)
    }

    /**
     * Notes linking to [relativePath], resolved with the same rules as
     * [resolveWikiLink]: a link only counts when it actually resolves to
     * this note (same-folder and explicit-path rules included), so two
     * notes sharing a name do not steal each other's backlinks.
     */
    suspend fun backlinks(relativePath: String): List<Note> {
        val links = dao.linksTargeting(
            nameKey = noteNameKey(relativePath),
            pathKey = notePathKey(relativePath),
        )
        if (links.isEmpty()) return emptyList()
        val candidates = dao.notePathsByNameLower(noteNameKey(relativePath))
        val sourcePaths = links
            .filter { link ->
                link.sourcePath != relativePath &&
                    (resolveWikiTarget(link.rawTarget, link.sourcePath, candidates)
                        as? WikiResolution.Resolved)?.relativePath == relativePath
            }
            .map { it.sourcePath }
            .distinct()
        return sourcePaths.mapNotNull { dao.getNote(it) }
            .sortedByDescending { it.lastModifiedTimeMillis }
    }

    /**
     * Create the note an unresolved wikilink points at (next to the source
     * note, or at the written folder path) and return it. Never overwrites:
     * an existing file at that path is adopted/opened instead.
     */
    suspend fun createNoteFromWikiTarget(
        target: String,
        sourcePath: String,
    ): Result<Note> = locker.withLock {
        if (isMergeInProgress()) {
            refreshConflictState()
            return@withLock failure(MergeConflictPendingException())
        }
        val repoPath = prefs.repoPath()
        val path = unresolvedWikiNotePath(target, sourcePath, defaultExtension())

        dao.getNote(path)?.let { return@withLock success(it) }
        val file = File(repoPath, path)
        if (file.exists()) {
            val note = Note.new(relativePath = path, content = file.readText())
            dao.ensureNoteFoldersFor(listOf(path))
            dao.insertNoteIndexed(note.withFsMetadata(repoPath))
            scheduleCommit("gitnote created $path")
            return@withLock success(note.withFsMetadata(repoPath))
        }

        val title = path.substringAfterLast('/')
            .substringBeforeLast('.', missingDelimiterValue = path.substringAfterLast('/'))
        val note = Note.new(relativePath = path, content = "# $title\n\n")
        writeNewNoteLocked(repoPath, note).onFailure {
            return@withLock failure(it)
        }
        scheduleCommit("gitnote created $path")
        success(note.withFsMetadata(repoPath))
    }

    /**
     * Store attachment files in the assets folder (deduplicated by content)
     * and return them so the editor can insert the markdown references.
     * Blocked while a merge conflict is unresolved, like every other write.
     */
    suspend fun addAttachments(
        sources: List<AttachmentSource>,
    ): Result<List<StoredAttachment>> = locker.withLock {
        if (isMergeInProgress()) {
            refreshConflictState()
            return@withLock failure(MergeConflictPendingException())
        }
        try {
            val repoPath = prefs.repoPath()
            val folder = assetsFolder()
            val stored = sources.map { source ->
                storeAttachment(repoPath, folder, source)
            }
            if (stored.any { !it.deduplicated }) {
                scheduleCommit(
                    "gitnote added ${stored.size} attachment(s)"
                )
            }
            success(stored)
        } catch (e: Exception) {
            Log.e(TAG, "can't store attachments: ${e.message}")
            failure(e)
        }
    }

    /**
     * Create a note from shared text in the inbox folder. The title comes
     * from the subject / first line / link, an existing note is never
     * overwritten, and the commit/push uses the usual debounced pipeline.
     *
     * While a merge conflict is unresolved nothing is written: the request
     * is stored as a pending capture (unless [enqueueIfConflict] is false,
     * i.e. the caller is already replaying the queue) and the result fails
     * with [MergeConflictPendingException].
     */
    suspend fun createSharedNote(
        subject: String?,
        text: String,
        enqueueIfConflict: Boolean = true,
    ): Result<Note> = locker.withLock {
        if (isMergeInProgress()) {
            if (enqueueIfConflict) {
                enqueuePendingCaptureLocked(
                    PendingCapture(
                        id = UUID.randomUUID().toString(),
                        type = PendingCaptureType.Share,
                        subject = subject.orEmpty(),
                        text = text,
                        date = "",
                        createdAtMillis = System.currentTimeMillis(),
                    )
                )
            }
            refreshConflictState()
            return@withLock failure(MergeConflictPendingException())
        }

        val repoPath = prefs.repoPath()
        val folder = inboxFolder()
        val title = shareNoteTitle(subject, text)
        val extension = defaultExtension()
        // check the index as well as the disk, case-insensitively: some
        // filesystems cannot tell "Note.md" and "note.md" apart
        val taken = dao.allNotePaths().mapTo(HashSet()) { it.lowercase() }
        val path = uniqueNotePath(folder, title, extension) { candidate ->
            candidate.lowercase() in taken ||
                File(repoPath, candidate).exists()
        }

        val note = Note.new(
            relativePath = path,
            content = shareNoteContent(subject, text),
        )
        writeNewNoteLocked(repoPath, note).onFailure {
            return@withLock failure(it)
        }
        scheduleCommit("gitnote created $path from share")
        success(note.withFsMetadata(repoPath))
    }

    /**
     * Create an inbox note from shared files (plus optional shared text):
     * the files move from the staging area into the assets folder
     * (deduplicated), the note embeds/links them with paths relative to the
     * inbox folder, and the staging copies are deleted on success. Conflict
     * handling matches [createSharedNote]: while a merge is unresolved the
     * request stays in the pending queue and nothing is written to the repo.
     */
    suspend fun createSharedNoteWithAttachments(
        subject: String?,
        text: String,
        attachments: List<PendingAttachment>,
        enqueueIfConflict: Boolean = true,
    ): Result<Note> = locker.withLock {
        if (isMergeInProgress()) {
            if (enqueueIfConflict) {
                enqueuePendingCaptureLocked(
                    PendingCapture(
                        id = UUID.randomUUID().toString(),
                        type = PendingCaptureType.ShareFiles,
                        subject = subject.orEmpty(),
                        text = text,
                        date = "",
                        createdAtMillis = System.currentTimeMillis(),
                        attachments = attachments,
                    )
                )
            }
            refreshConflictState()
            return@withLock failure(MergeConflictPendingException())
        }

        val context = MyApp.appModule.context
        val stagingRoot = AttachmentImporter.stagingRoot(context)
        val sources = attachments.mapNotNull { attachment ->
            val staged = File(stagingRoot, attachment.stagingPath)
            if (!staged.isFile) {
                Log.e(TAG, "staged attachment missing: ${attachment.stagingPath}")
                null
            } else {
                AttachmentSource(
                    file = staged,
                    displayName = attachment.displayName,
                    mimeType = attachment.mimeType,
                    sizeBytes = attachment.sizeBytes,
                )
            }
        }
        if (sources.isEmpty()) {
            return@withLock failure(Exception("shared files are no longer available"))
        }

        try {
            val repoPath = prefs.repoPath()
            val folder = inboxFolder()
            val stored = sources.map { source ->
                storeAttachment(repoPath, assetsFolder(), source)
            }

            val title = when {
                subject.isNullOrBlank() && text.isBlank() ->
                    sanitizeNoteTitle(
                        stored.first().relativePath.substringAfterLast('/')
                            .substringBeforeLast(
                                '.',
                                missingDelimiterValue = stored.first().relativePath
                                    .substringAfterLast('/')
                            ),
                        fallback = "Shared file",
                    )
                else -> shareNoteTitle(subject, text)
            }
            val taken = dao.allNotePaths().mapTo(HashSet()) { it.lowercase() }
            val path = uniqueNotePath(folder, title, defaultExtension()) { candidate ->
                candidate.lowercase() in taken || File(repoPath, candidate).exists()
            }

            val references = stored.joinToString("\n\n") { attachment ->
                attachmentMarkdown(folder, attachment)
            }
            val body = if (text.isBlank() && subject.isNullOrBlank()) {
                "# $title\n\n$references\n"
            } else {
                shareNoteContent(subject, text) + "\n" + references + "\n"
            }

            val note = Note.new(relativePath = path, content = body)
            writeNewNoteLocked(repoPath, note).onFailure {
                return@withLock failure(it)
            }
            // the bytes now live in the repository: staging copies can go
            sources.forEach { it.file.delete() }
            scheduleCommit("gitnote created $path from share")
            success(note.withFsMetadata(repoPath))
        } catch (e: Exception) {
            Log.e(TAG, "can't create shared note with attachments: ${e.message}")
            failure(e)
        }
    }

    /**
     * Open today's (or [date]'s) daily note, creating it from the template
     * when it does not exist yet. Serialized by [locker], so tapping the
     * widget / FAB repeatedly cannot create duplicates. Conflict handling
     * matches [createSharedNote].
     */
    suspend fun openOrCreateDailyNote(
        date: LocalDate = LocalDate.now(),
        enqueueIfConflict: Boolean = true,
    ): Result<Note> = locker.withLock {
        val repoPath = prefs.repoPath()
        val path = dailyNotePath(dailyFolder(), date, defaultExtension())

        dao.getNote(path)?.let { return@withLock success(it) }
        // same daily note under a different case (folder renamed on desktop)
        dao.allNotePaths()
            .firstOrNull { it.equals(path, ignoreCase = true) }
            ?.let { existingPath ->
                dao.getNote(existingPath)?.let { return@withLock success(it) }
            }

        if (isMergeInProgress()) {
            if (enqueueIfConflict) {
                enqueuePendingCaptureLocked(
                    PendingCapture(
                        id = UUID.randomUUID().toString(),
                        type = PendingCaptureType.Daily,
                        subject = "",
                        text = "",
                        date = dailyNoteName(date),
                        createdAtMillis = System.currentTimeMillis(),
                    )
                )
            }
            refreshConflictState()
            return@withLock failure(MergeConflictPendingException())
        }

        val file = File(repoPath, path)
        if (file.exists()) {
            // on disk but not indexed yet (created by another editor, or the
            // index has not caught up): adopt it instead of overwriting
            val note = Note.new(relativePath = path, content = file.readText())
            dao.ensureNoteFoldersFor(listOf(path))
            dao.insertNoteIndexed(note.withFsMetadata(repoPath))
            scheduleCommit("gitnote created $path")
            return@withLock success(note.withFsMetadata(repoPath))
        }

        val note = Note.new(
            relativePath = path,
            content = renderDailyTemplate(prefs.dailyTemplate.get(), date),
        )
        writeNewNoteLocked(repoPath, note).onFailure {
            return@withLock failure(it)
        }
        scheduleCommit("gitnote created $path")
        success(note.withFsMetadata(repoPath))
    }

    /** Write a brand new note file + index row. Caller holds [locker]. */
    private suspend fun writeNewNoteLocked(repoPath: String, note: Note): Result<Unit> {
        return try {
            val file = File(repoPath, note.relativePath)
            file.parentFile?.mkdirs()
            // createNewFile is atomic: never truncate an existing note
            if (!file.createNewFile()) {
                return failure(Exception("${note.relativePath} already exists"))
            }
            file.writeText(note.content)
            dao.ensureNoteFoldersFor(listOf(note.relativePath))
            dao.insertNoteIndexed(note.withFsMetadata(repoPath))
            success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "can't create ${note.relativePath}: ${e.message}")
            failure(e)
        }
    }

    suspend fun pendingCaptures(): List<PendingCapture> =
        decodePendingCaptures(prefs.pendingQuickCaptures.get())

    suspend fun enqueuePendingCapture(capture: PendingCapture) {
        pendingLocker.withLock {
            val queue = pendingCaptures()
            // a daily note only needs to be queued once per day
            val duplicate = queue.any {
                it.id == capture.id ||
                    (capture.type == PendingCaptureType.Daily &&
                        it.type == PendingCaptureType.Daily &&
                        it.date == capture.date)
            }
            if (!duplicate) {
                prefs.pendingQuickCaptures.update(
                    encodePendingCaptures(queue + capture)
                )
            }
        }
    }

    /** Same as [enqueuePendingCapture] for callers already holding [locker]. */
    private suspend fun enqueuePendingCaptureLocked(capture: PendingCapture) =
        enqueuePendingCapture(capture)

    /**
     * Replay queued share / daily requests (after setup, or after a merge
     * conflict was resolved). Returns the last note created/opened so the
     * caller can navigate to it. Items that still cannot be written (merge
     * conflict again, IO error) stay in the queue.
     */
    suspend fun processPendingCaptures(): Result<Note?> {
        var lastNote: Note? = null
        for (capture in pendingCaptures()) {
            val result = when (capture.type) {
                PendingCaptureType.Share -> createSharedNote(
                    subject = capture.subject.ifEmpty { null },
                    text = capture.text,
                    enqueueIfConflict = false,
                )

                PendingCaptureType.ShareFiles -> createSharedNoteWithAttachments(
                    subject = capture.subject.ifEmpty { null },
                    text = capture.text,
                    attachments = capture.attachments,
                    enqueueIfConflict = false,
                )

                PendingCaptureType.Daily -> {
                    val date = try {
                        LocalDate.parse(capture.date)
                    } catch (_: Exception) {
                        LocalDate.now()
                    }
                    openOrCreateDailyNote(date, enqueueIfConflict = false)
                }
            }
            result.onSuccess { note ->
                lastNote = note
                pendingLocker.withLock {
                    prefs.pendingQuickCaptures.update(
                        encodePendingCaptures(
                            pendingCaptures().filter { it.id != capture.id }
                        )
                    )
                }
            }.onFailure { err ->
                if (err is MergeConflictPendingException) {
                    // still blocked: keep this and every later capture queued
                    return success(lastNote)
                }
                Log.e(TAG, "pending capture ${capture.id} failed: ${err.message}")
            }
        }
        return success(lastNote)
    }

    /* ------------------------------------------------------------------ */
    /*  merge conflicts                                                    */
    /* ------------------------------------------------------------------ */

    suspend fun conflictSide(path: String, side: ConflictSide): Result<String?> =
        gitManager.conflictSide(path, side)

    /** Re-read the merge state (e.g. after a restart) into [syncState]. */
    suspend fun refreshConflictState() {
        val (inProgress, paths) = gitManager.mergeState().getOrNull() ?: return
        if (inProgress) {
            _syncState.emit(SyncState.Conflict(paths))
        }
    }

    suspend fun resolveConflict(path: String, content: String?): Result<Unit> =
        locker.withLock {
            gitManager.resolveConflict(path, content).onFailure { err ->
                _syncState.emit(SyncState.Error(err.message))
                return@withLock failure(err)
            }
            val (_, paths) = gitManager.mergeState().getOrDefault(true to emptyList())
            _syncState.emit(SyncState.Conflict(paths))
            success(Unit)
        }

    /**
     * Keep both versions: ours stays at [path], theirs is written to a
     * "(conflict copy)" file next to it. When one side deleted the file,
     * keeping both just keeps the surviving version.
     */
    suspend fun resolveConflictKeepBoth(path: String): Result<Unit> = locker.withLock {
        val ours = gitManager.conflictSide(path, ConflictSide.Ours).getOrNull()
        val theirs = gitManager.conflictSide(path, ConflictSide.Theirs).getOrNull()

        val kept = ours ?: theirs
        val copyContent = if (ours != null) theirs else null

        if (copyContent != null) {
            val repoPath = prefs.repoPath()
            val copyPath = conflictCopyPath(path) { candidate ->
                File(repoPath, candidate).exists()
            }
            val copyFile = File(repoPath, copyPath)
            copyFile.parentFile?.mkdirs()
            copyFile.writeText(copyContent)
        }

        gitManager.resolveConflict(path, kept).onFailure { err ->
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }
        val (_, paths) = gitManager.mergeState().getOrDefault(true to emptyList())
        _syncState.emit(SyncState.Conflict(paths))
        success(Unit)
    }

    /** Create the merge commit, re-index, then push like a normal sync. */
    suspend fun completeMergeAndPush(): Result<Unit> = locker.withLock {
        val author = prefs.gitAuthor()

        gitManager.completeMerge(author).onFailure { err ->
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }
        pendingCommitMessage = null

        indexLocked(force = false).onFailure { err ->
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }

        if (prefs.remoteUrl.get().isNotEmpty()) {
            _syncState.emit(SyncState.Push)
            gitManager.push(prefs.cred()).onFailure { err ->
                _syncState.emit(SyncState.Error(err.message))
                return@withLock failure(err)
            }
        }

        _syncState.emit(SyncState.Ok(false))
        success(Unit)
    }

    /** Back to the state before the pull, then re-index from scratch. */
    suspend fun abortMerge(): Result<Unit> = locker.withLock {
        gitManager.abortMerge().onFailure { err ->
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }
        pendingCommitMessage = null

        indexLocked(force = true).onFailure { err ->
            _syncState.emit(SyncState.Error(err.message))
            return@withLock failure(err)
        }

        _syncState.emit(SyncState.Ok(false))
        success(Unit)
    }

    /* ------------------------------------------------------------------ */
    /*  note history                                                       */
    /* ------------------------------------------------------------------ */

    suspend fun fileHistory(path: String): Result<List<NoteHistoryEntry>> =
        gitManager.fileHistory(path)

    suspend fun fileContentAt(oid: String, path: String): Result<String?> =
        gitManager.fileContentAt(oid, path)

    suspend fun deletedNotes(): Result<List<DeletedNoteEntry>> =
        gitManager.deletedFiles()

    /**
     * Restore an old version as a new commit (history is never rewritten).
     * Works whether the note currently exists or not.
     */
    suspend fun restoreNoteVersion(
        path: String,
        oid: String,
        pathAtCommit: String,
    ): Result<Unit> {
        val content = gitManager.fileContentAt(oid, pathAtCommit).getOrNull()
            ?: return failure(Exception("version not found for $pathAtCommit"))
        return writeRestoredNote(path, content, "gitnote restored $path from ${oid.take(7)}")
    }

    /** Restore a deleted note at its old path; never overwrites a new file. */
    suspend fun restoreDeletedNote(entry: DeletedNoteEntry): Result<Unit> {
        val repoPath = prefs.repoPath()
        if (File(repoPath, entry.path).exists() || dao.getNote(entry.path) != null) {
            return failure(
                Exception("${entry.path} already exists, not overwriting it")
            )
        }
        val content = gitManager.fileContentAt(entry.parentOid, entry.path).getOrNull()
            ?: return failure(Exception("deleted version not found for ${entry.path}"))
        return writeRestoredNote(
            entry.path,
            content,
            "gitnote restored deleted ${entry.path}"
        )
    }

    private suspend fun writeRestoredNote(
        path: String,
        content: String,
        commitMessage: String,
    ): Result<Unit> = update(commitMessage = commitMessage) {
        val rootPath = prefs.repoPath()
        val file = File(rootPath, path)
        file.parentFile?.mkdirs()
        file.writeText(content)

        dao.ensureNoteFoldersFor(listOf(path))
        val existing = dao.getNote(path)
        val note = (existing ?: Note.new(relativePath = path)).copy(content = content)
        dao.insertNoteIndexed(note.withFsMetadata(rootPath))

        success(Unit)
    }

    /**
     * Stores the file system state next to the note, so the incremental indexer
     * can later tell if the file was modified without reading it.
     */
    private fun Note.withFsMetadata(rootPath: String): Note {
        return try {
            val file = this.toFileFs(rootPath)
            this.copy(
                fsModifiedTimeMillis = file.lastModifiedTime().toMillis(),
                sizeBytes = file.fileSize(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "can't read fs metadata of $relativePath: ${e.message}")
            this
        }
    }
}