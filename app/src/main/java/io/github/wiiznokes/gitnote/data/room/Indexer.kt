package io.github.wiiznokes.gitnote.data.room

import android.util.Log
import io.github.wiiznokes.gitnote.data.platform.NodeFs
import io.github.wiiznokes.gitnote.manager.Progress
import io.github.wiiznokes.gitnote.manager.isExtensionSupportedCached

private const val TAG = "Indexer"

/**
 * Number of notes written per batch. A note can be up to
 * [LIMIT_FILE_SIZE_DB] bytes, so batching keeps the memory usage bounded
 * while still limiting the number of transactions.
 */
private const val BATCH_SIZE = 500

data class IndexReport(
    val scanned: Int = 0,
    val upserted: Int = 0,
    val deleted: Int = 0,
    val foldersAdded: Int = 0,
    val foldersDeleted: Int = 0,
) {
    val hasChanges: Boolean
        get() = upserted > 0 || deleted > 0 || foldersAdded > 0 || foldersDeleted > 0
}

/**
 * Incremental index of the git worktree.
 *
 * Instead of dropping the whole database and re-reading every note, it walks
 * the worktree and only reads the files whose (mtime, size) changed since the
 * last index. Files that disappeared are deleted from the index in the same
 * transaction.
 *
 * Use [RepoDatabaseDao.clearAndInit] for a full rebuild.
 */
object Indexer {

    suspend fun incremental(
        dao: RepoDatabaseDao,
        rootPath: String,
        timestamps: Map<String, Long>,
        progressCb: ((Progress) -> Unit)? = null,
    ): IndexReport {

        val root = NodeFs.Folder.fromPath(rootPath)
        val rootLength = root.path.length + 1

        val knownNotes = dao.noteIndexRows().associateBy { it.relativePath }
        val knownFolders = dao.folderPaths().toHashSet()

        val seenNotes = HashSet<String>(knownNotes.size)
        val seenFolders = HashSet<String>(knownFolders.size + 8)
        // the root folder always exists, and is never "deleted"
        seenFolders.add("")

        val pendingNotes = ArrayList<Note>(BATCH_SIZE)
        val pendingFolders = ArrayList<NoteFolder>(32)

        var scanned = 0
        var upserted = 0
        var foldersAdded = 0
        var folderCount = 0

        suspend fun flushNotes() {
            if (pendingNotes.isEmpty()) return
            dao.upsertNotesIndexed(ArrayList(pendingNotes))
            pendingNotes.clear()
        }

        val stack = ArrayDeque<NodeFs.Folder>()
        stack.addLast(root)

        while (stack.isNotEmpty()) {
            val folder = stack.removeLast()

            folder.forEachNodeFs { nodeFs ->
                when (nodeFs) {
                    is NodeFs.File -> {
                        scanned++

                        if (!isExtensionSupportedCached(nodeFs.extension.text)) {
                            return@forEachNodeFs
                        }

                        val size = nodeFs.fileSize()
                        if (size > LIMIT_FILE_SIZE_DB) {
                            Log.d(TAG, "skipped ${nodeFs.path}: size above $LIMIT_FILE_SIZE_DB")
                            return@forEachNodeFs
                        }

                        val relativePath = nodeFs.path.substring(rootLength)
                        seenNotes.add(relativePath)

                        val fsModifiedTimeMillis = nodeFs.lastModifiedTime().toMillis()
                        val known = knownNotes[relativePath]

                        // unchanged since the last index: do not read the file again
                        if (known != null
                            && known.fsModifiedTimeMillis == fsModifiedTimeMillis
                            && known.sizeBytes == size
                        ) {
                            return@forEachNodeFs
                        }

                        pendingNotes.add(
                            Note.new(
                                relativePath = relativePath,
                                content = nodeFs.readText(),
                                lastModifiedTimeMillis = timestamps[relativePath]
                                    ?: fsModifiedTimeMillis,
                                fsModifiedTimeMillis = fsModifiedTimeMillis,
                                sizeBytes = size,
                            )
                        )
                        upserted++

                        if (pendingNotes.size >= BATCH_SIZE) {
                            flushNotes()
                        }
                    }

                    is NodeFs.Folder -> {
                        if (nodeFs.isHidden() || nodeFs.isSym()) {
                            return@forEachNodeFs
                        }

                        val relativePath = nodeFs.path.substring(rootLength)
                        seenFolders.add(relativePath)

                        if (knownFolders.add(relativePath)) {
                            pendingFolders.add(NoteFolder.new(relativePath = relativePath))
                            foldersAdded++
                        }

                        if (folderCount % 20 == 0) {
                            progressCb?.invoke(Progress.GeneratingDatabase(relativePath))
                        }
                        folderCount++

                        stack.addLast(nodeFs)
                    }
                }
            }
        }

        val deletedNotePaths = knownNotes.keys.filterNot { seenNotes.contains(it) }
        val deletedFolderPaths = knownFolders.filterNot { seenFolders.contains(it) }

        dao.applyIndexChanges(
            upsertedNotes = ArrayList(pendingNotes),
            insertedFolders = ArrayList(pendingFolders),
            deletedNotePaths = deletedNotePaths,
            deletedFolderPaths = deletedFolderPaths,
        )

        val report = IndexReport(
            scanned = scanned,
            upserted = upserted,
            deleted = deletedNotePaths.size,
            foldersAdded = foldersAdded,
            foldersDeleted = deletedFolderPaths.size,
        )

        Log.d(TAG, "incremental index done: $report")

        return report
    }
}