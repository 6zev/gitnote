package io.github.wiiznokes.gitnote.manager

import android.util.Log
import androidx.annotation.Keep
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.ui.model.ConflictSide
import io.github.wiiznokes.gitnote.ui.model.Cred
import io.github.wiiznokes.gitnote.ui.model.DeletedNoteEntry
import io.github.wiiznokes.gitnote.ui.model.GitAuthor
import io.github.wiiznokes.gitnote.ui.model.NoteHistoryEntry
import io.github.wiiznokes.gitnote.ui.model.PullOutcome
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.Result.Companion.failure
import kotlin.Result.Companion.success


enum class GitExceptionType {
    InitLib,
    RepoAlreadyInit,
    RepoNotInit,
    Other
}

class GitException(
    val type: GitExceptionType,
    message: String?
) : Exception(getMessage(type, message)) {

    companion object {
        private fun getMessage(
            type: GitExceptionType,
            message: String?
        ): String? =
            message ?: if (type != GitExceptionType.Other) type.name else null

    }

    constructor(message: String) : this(GitExceptionType.Other, message)
    constructor(type: GitExceptionType) : this(type, null)
}

class GitManager {

    companion object {
        private const val TAG = "GitManager"

        init {
            Log.d(TAG, "init")
            System.loadLibrary("git_wrapper")
        }
    }

    private val uiHelper = MyApp.appModule.uiHelper

    private val locker = Mutex()
    var isRepoInitialized = false
        private set
    private var isLibInitialized = false

    private suspend fun <T> safelyAccessLibGit2(f: suspend () -> T): Result<T> = locker.withLock {
        try {
            if (!isLibInitialized) {
                val res = initLib()
                Log.d(TAG, "res on init = $res")
                if (res < 0) {
                    throw GitException(GitExceptionType.InitLib)
                }
                isLibInitialized = true
            }
            success(f())
        } catch (e: Exception) {
            e.printStackTrace()
            failure(e)
        }
    }


    suspend fun createRepo(repoPath: String): Result<Unit> = safelyAccessLibGit2 {
        Log.d(TAG, "create repo: $repoPath")

        if (isRepoInitialized) throw GitException(GitExceptionType.RepoAlreadyInit)

        val res = createRepoLib(repoPath)
        if (res < 0) {
            throw GitException(uiHelper.getString(R.string.error_create_repo, res.toString()))
        }
        isRepoInitialized = true
    }


    suspend fun openRepo(repoPath: String): Result<Unit> = safelyAccessLibGit2 {
        Log.d(TAG, "open repo: $repoPath")
        if (isRepoInitialized) return@safelyAccessLibGit2

        val res = openRepoLib(repoPath)
        if (res < 0) {
            throw GitException(uiHelper.getString(R.string.error_open_repo, res))
        }
        isRepoInitialized = true
    }

    private var actualCb: ((Int) -> Boolean)? = null

    /**
     * This function is called from native code
     */
    @Keep
    fun progressCb(progress: Int): Boolean {
        return actualCb?.invoke(progress) != false
    }

    suspend fun cloneRepo(
        repoPath: String,
        repoUrl: String,
        cred: Cred?,
        progressCallback: (Int) -> Boolean
    ): Result<Unit> = safelyAccessLibGit2 {
        Log.d(TAG, "clone repo: $repoPath, $repoUrl")

        if (isRepoInitialized) throw GitException(GitExceptionType.RepoAlreadyInit)

        actualCb = progressCallback

        val res = cloneRepoLib(
            repoPath = repoPath,
            remoteUrl = repoUrl,
            cred = cred,
            progressCallback = this
        )

        actualCb = null

        if (res < 0) {
            throw GitException(uiHelper.getString(R.string.error_clone_repo, res))
        }

        isRepoInitialized = true

    }

    // todo: update this shit
    suspend fun lastCommit(): String = safelyAccessLibGit2 {
        Log.d(TAG, "last commit")
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        lastCommitLib()
    }.getOrDefault("") ?: ""

    suspend fun commitAll(author: GitAuthor, message: String): Result<Unit> = safelyAccessLibGit2 {
        Log.d(TAG, "commit all: ${author.name}")
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)

        var res = isChangeLib()

        if (res < 0) {
            throw GitException(uiHelper.getString(R.string.error_commit_file_change, res))
        }

        if (res == 0) {
            // nothing to commit
            Log.d(TAG, "nothing to commit")
            return@safelyAccessLibGit2
        }

        res = commitAllLib(author.name, author.email, message)
        if (res < 0) {
            throw GitException(uiHelper.getString(R.string.error_commit_repo, res.toString()))
        }

    }

    suspend fun currentSignature(): GitAuthor? = safelyAccessLibGit2 {
        Log.d(TAG, "currentSignature")
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)

        currentSignatureLib()
    }.getOrNull()?.let { GitAuthor(name = it.first, email = it.second) }

    suspend fun push(cred: Cred?): Result<Unit> = safelyAccessLibGit2 {
        Log.d(TAG, "push")
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        val res = pushLib(cred)

        if (res < 0) {
            Log.d(TAG, "push: $res")
            val msg = uiHelper.getString(R.string.error_push_repo, res.toString())
            Log.d(TAG, "push: $msg")

            throw Exception(uiHelper.getString(R.string.error_push_repo, res.toString()))
        }

    }

    suspend fun pull(cred: Cred?, author: GitAuthor): Result<PullOutcome> =
        safelyAccessLibGit2 {
            Log.d(TAG, "pull")
            if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)

            when (val res = pullLib(cred, author.name, author.email)) {
                0 -> PullOutcome.Clean
                // merge stopped on conflicts: the repo is in merge state and
                // must be resolved/aborted, it is not a failed pull
                1 -> PullOutcome.Conflict(mergeStateLocked().second)
                else -> throw Exception(
                    uiHelper.getString(R.string.error_pull_repo, res.toString())
                )
            }
        }

    /* ------------------------------------------------------------------ */
    /*  conflict + history                                                 */
    /* ------------------------------------------------------------------ */

    /** (merge in progress, conflicted paths); caller must hold the lock. */
    private fun mergeStateLocked(): Pair<Boolean, List<String>> {
        val paths = ArrayList<String>()
        val res = mergeStateLib(paths)
        if (res < 0) throw Exception("mergeStateLib error $res")
        return (res == 1) to paths
    }

    suspend fun mergeState(): Result<Pair<Boolean, List<String>>> = safelyAccessLibGit2 {
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        mergeStateLocked()
    }

    /** Content of one side of a conflict, null when that side deleted it. */
    suspend fun conflictSide(path: String, side: ConflictSide): Result<String?> =
        safelyAccessLibGit2 {
            if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
            conflictSideLib(path, side.code)
        }

    /** Resolve one conflict; null content deletes the file. */
    suspend fun resolveConflict(path: String, content: String?): Result<Unit> =
        safelyAccessLibGit2 {
            if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
            val res = resolveConflictLib(path, content)
            if (res < 0) throw Exception("resolveConflictLib error $res")
        }

    suspend fun completeMerge(author: GitAuthor): Result<Unit> = safelyAccessLibGit2 {
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        val res = completeMergeLib(author.name, author.email)
        if (res < 0) throw Exception("completeMergeLib error $res")
    }

    suspend fun abortMerge(): Result<Unit> = safelyAccessLibGit2 {
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        val res = abortMergeLib()
        if (res < 0) throw Exception("abortMergeLib error $res")
    }

    suspend fun fileHistory(path: String): Result<List<NoteHistoryEntry>> =
        safelyAccessLibGit2 {
            if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
            val raw = ArrayList<String>()
            val res = fileHistoryLib(path, raw)
            if (res < 0) throw Exception("fileHistoryLib error $res")
            raw.mapNotNull { decodeHistoryEntry(it) }
        }

    suspend fun fileContentAt(oid: String, path: String): Result<String?> =
        safelyAccessLibGit2 {
            if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
            fileContentAtLib(oid, path)
        }

    suspend fun deletedFiles(): Result<List<DeletedNoteEntry>> = safelyAccessLibGit2 {
        if (!isRepoInitialized) throw GitException(GitExceptionType.RepoNotInit)
        val raw = ArrayList<String>()
        val res = deletedFilesLib(raw)
        if (res < 0) throw Exception("deletedFilesLib error $res")
        raw.mapNotNull { decodeDeletedEntry(it) }
    }

    suspend fun getTimestamps(): Result<HashMap<String, Long>> = safelyAccessLibGit2 {
        Log.d(TAG, "getTimestamps")

        val h: HashMap<String, Long> = HashMap()

        val res = getTimestampsLib(h)

        if (res < 0) {
            throw Exception("getTimestampsLib error $res")
        }
        h
    }


    fun closeRepoWithoutLock() {
        if (isRepoInitialized) closeRepoLib()
        isRepoInitialized = false
    }

    suspend fun closeRepo() = safelyAccessLibGit2 {
        closeRepoWithoutLock()
    }

    suspend fun shutdown() = safelyAccessLibGit2 {
        closeRepoWithoutLock()
        if (isLibInitialized) freeLib()
        isLibInitialized = false
    }

}

private external fun initLib(
    homePath: String = MyApp.appModule.context.filesDir.toPath().toString()
): Int

private external fun createRepoLib(repoPath: String): Int

private external fun openRepoLib(repoPath: String): Int

private external fun cloneRepoLib(
    repoPath: String,
    remoteUrl: String,
    cred: Cred?,
    progressCallback: GitManager
): Int


private external fun lastCommitLib(): String?

private external fun commitAllLib(name: String, email: String, message: String): Int
private external fun currentSignatureLib(): Pair<String, String>?
private external fun pushLib(cred: Cred?): Int
private external fun pullLib(cred: Cred?, name: String, email: String): Int

private external fun freeLib()


private external fun closeRepoLib()

private external fun isChangeLib(): Int

private external fun getTimestampsLib(timestamps: HashMap<String, Long>): Int

external fun generateSshKeysLib(): Pair<String, String>

// return true if url is ssh
external fun getUrlInfoLib(url: String): Boolean?


/**
 * Entries come from Rust encoded with unit separators, in the order of
 * `file_history_lib` / `deleted_files_lib` in lib.rs. Fields never contain
 * the separator (Rust replaces it), so a plain split is safe.
 */
private const val FIELD_SEPARATOR = "\u001F"

internal fun decodeHistoryEntry(raw: String): NoteHistoryEntry? {
    val parts = raw.split(FIELD_SEPARATOR)
    if (parts.size != 6) return null
    return NoteHistoryEntry(
        oid = parts[0],
        timeMillis = parts[1].toLongOrNull() ?: return null,
        authorName = parts[2],
        authorEmail = parts[3],
        message = parts[4],
        path = parts[5],
    )
}

internal fun decodeDeletedEntry(raw: String): DeletedNoteEntry? {
    val parts = raw.split(FIELD_SEPARATOR)
    if (parts.size != 7) return null
    return DeletedNoteEntry(
        path = parts[0],
        deletionOid = parts[1],
        parentOid = parts[2],
        timeMillis = parts[3].toLongOrNull() ?: return null,
        authorName = parts[4],
        authorEmail = parts[5],
        message = parts[6],
    )
}

private external fun mergeStateLib(outPaths: ArrayList<String>): Int
private external fun conflictSideLib(path: String, side: Int): String?
private external fun resolveConflictLib(path: String, content: String?): Int
private external fun completeMergeLib(name: String, email: String): Int
private external fun abortMergeLib(): Int
private external fun fileHistoryLib(path: String, outEntries: ArrayList<String>): Int
private external fun fileContentAtLib(oid: String, path: String): String?
private external fun deletedFilesLib(outEntries: ArrayList<String>): Int
