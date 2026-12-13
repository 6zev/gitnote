package io.github.wiiznokes.gitnote.data.room

import android.util.Log
import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import io.github.wiiznokes.gitnote.data.platform.NodeFs
import io.github.wiiznokes.gitnote.manager.Progress
import io.github.wiiznokes.gitnote.manager.isExtensionSupportedCached
import io.github.wiiznokes.gitnote.ui.model.GridNote
import io.github.wiiznokes.gitnote.ui.model.SortOrder
import io.github.wiiznokes.gitnote.ui.screen.app.DrawerFolderModel
import io.requery.android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.nio.ByteBuffer
import java.nio.ByteOrder


private const val TAG = "Dao"

/** Notes bigger than this are not indexed at all. */
internal const val LIMIT_FILE_SIZE_DB = 2L * 1024 * 1024

@Dao
interface RepoDatabaseDao {

    @Transaction
    suspend fun clearAndInit(
        rootPath: String,
        timestamps: HashMap<String, Long>,
        progressCb: ((Progress) -> Unit)? = null
    ) {
        Log.d(TAG, "clearAndInit")
        clearDatabase()

        val rootFs = NodeFs.Folder.fromPath(rootPath)
        val rootFolder = NoteFolder.new(
            relativePath = "",
        )

        val notes = mutableListOf<Note>()
        val folders = mutableListOf<NoteFolder>()

        folders.add(rootFolder)

        val rootLength = rootFs.path.length + 1

        var folderCount = 0

        val stack = ArrayDeque<NodeFs.Folder>()
        stack.add(rootFs)

        while (stack.isNotEmpty()) {
            val folder = stack.removeLast()

            folder.forEachNodeFs { nodeFs ->

                when (nodeFs) {
                    is NodeFs.File -> {
                        if (!isExtensionSupportedCached(nodeFs.extension.text)) {
                            //Log.d(TAG, "skipped ${nodeFs.path} because extension not supported")
                            return@forEachNodeFs
                        }

                        val fileSize = nodeFs.fileSize()
                        if (fileSize > LIMIT_FILE_SIZE_DB) {
                            Log.d(
                                TAG,
                                "skipped ${nodeFs.path} because size was above $LIMIT_FILE_SIZE_DB ($fileSize)"
                            )
                            return@forEachNodeFs
                        }

                        val relativePath = nodeFs.path.substring(startIndex = rootLength)
                        val fsModifiedTimeMillis = nodeFs.lastModifiedTime().toMillis()
                        val note = Note.new(
                            relativePath = relativePath,
                            lastModifiedTimeMillis = timestamps[relativePath]
                                ?: fsModifiedTimeMillis,
                            content = nodeFs.readText(),
                            fsModifiedTimeMillis = fsModifiedTimeMillis,
                            sizeBytes = fileSize,
                        )

                        notes.add(note)
                        if (notes.size >= 1000) {
                            insertNotes(notes)
                            notes.clear()
                        }
                        //Log.d(TAG, "add note: $note")
                    }

                    is NodeFs.Folder -> {
                        if (nodeFs.isHidden() || nodeFs.isSym()) {
                            return@forEachNodeFs
                        }
                        val noteFolder = NoteFolder.new(
                            relativePath = nodeFs.path.substring(startIndex = rootLength),
                        )
                        //Log.d(TAG, "add noteFolder: $noteFolder")
                        folders.add(noteFolder)

                        if (folders.size >= 1000) {
                            insertFolders(folders)
                            folders.clear()
                        }

                        if (folderCount % 20 == 0) {
                            progressCb?.invoke(Progress.GeneratingDatabase(noteFolder.relativePath))
                        }
                        folderCount += 1

                        stack.addLast(nodeFs)
                    }
                }
            }
        }

        insertNotes(notes)
        insertFolders(folders)
    }


    @Query("SELECT * FROM Notes WHERE relativePath = :relativePath")
    suspend fun getNote(relativePath: String): Note?

    /** Lightweight projection for the home-screen widget: no content read. */
    data class RecentNote(
        val relativePath: String,
        val fileName: String,
        val lastModifiedTimeMillis: Long,
    )

    @Query(
        """
        SELECT relativePath, fileName, lastModifiedTimeMillis FROM Notes
        ORDER BY lastModifiedTimeMillis DESC LIMIT 1
        """
    )
    suspend fun mostRecentNote(): RecentNote?

    /** Every indexed note path; used to avoid name collisions on share. */
    @Query("SELECT relativePath FROM Notes")
    suspend fun allNotePaths(): List<String>

    @Query("SELECT * FROM NoteFolders WHERE relativePath = ''")
    suspend fun rootNoteFolder(): NoteFolder

    @Query(
        """
    SELECT EXISTS(
        SELECT 1 FROM Notes WHERE relativePath = :relativePath
    )
    """
    )
    suspend fun isNoteExist(relativePath: String): Boolean

    @RawQuery(observedEntities = [Note::class])
    fun gridNotesRaw(query: SupportSQLiteQuery): PagingSource<Int, GridNote>

    fun gridNotes(
        currentNoteFolderRelativePath: String,
        sortOrder: SortOrder,
    ): PagingSource<Int, GridNote> {

        val (sortColumn, order) = when (sortOrder) {
            SortOrder.AZ -> "fileName" to "ASC"
            SortOrder.ZA -> "fileName" to "DESC"
            SortOrder.MostRecent -> "lastModifiedTimeMillis" to "DESC"
            SortOrder.Oldest -> "lastModifiedTimeMillis" to "ASC"
        }

        val sql = """
            WITH RECURSIVE descendant_folders(folderPath) AS (
                SELECT ?
                UNION ALL
                SELECT f.relativePath
                FROM NoteFolders AS f
                JOIN descendant_folders AS d ON parentPath(f.relativePath) = d.folderPath
            )
            SELECT *,
                   CASE 
                       WHEN COUNT(*) OVER (PARTITION BY fileName) = 1 THEN 1
                       ELSE 0
                   END AS isUnique
            FROM Notes
            WHERE parentPath IN (SELECT folderPath FROM descendant_folders)
            ORDER BY $sortColumn $order
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(currentNoteFolderRelativePath))
        return this.gridNotesRaw(query)
    }

    fun gridNotesWithQuery(
        currentNoteFolderRelativePath: String,
        sortOrder: SortOrder,
        query: String,
    ): PagingSource<Int, GridNote> {

        val (sortColumn, order) = when (sortOrder) {
            SortOrder.AZ -> "fileName" to "ASC"
            SortOrder.ZA -> "fileName" to "DESC"
            SortOrder.MostRecent -> "lastModifiedTimeMillis" to "DESC"
            SortOrder.Oldest -> "lastModifiedTimeMillis" to "ASC"
        }

        fun ftsEscape(query: String): String {

            // todo: change this when FTS5 is supported by room https://issuetracker.google.com/issues/146824830
            val specialChars: List<CharSequence> =
                listOf("\"", "*", "-", "(", ")", "<", ">", ":", "^", "~", "'", "AND", "OR", "NOT")

            if (specialChars.any { query.contains(it) }) {
                val escapedQuery = query.replace("\"", "\"\"")
                return "\"$escapedQuery\" * "
            } else {
                return "$query*"
            }
        }

        val sql = """
            WITH RECURSIVE descendant_folders(folderPath) AS (
                SELECT ?
                UNION ALL
                SELECT f.relativePath
                FROM NoteFolders AS f
                JOIN descendant_folders AS d ON parentPath(f.relativePath) = d.folderPath
            )
            SELECT Notes.*, rank(matchinfo(NotesFts, 'pcx')) AS score,
                   CASE 
                       WHEN COUNT(*) OVER (PARTITION BY Notes.fileName) = 1 THEN 1
                       ELSE 0
                   END AS isUnique
            FROM Notes
            JOIN NotesFts ON NotesFts.rowid = Notes.rowid
            WHERE
                Notes.parentPath IN (SELECT folderPath FROM descendant_folders)
                AND
                NotesFts MATCH :query
            ORDER BY score DESC, $sortColumn $order
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(currentNoteFolderRelativePath, ftsEscape(query)))


        return this.gridNotesRaw(query)
    }


    @RawQuery(observedEntities = [Note::class, NoteFolder::class])
    fun gridDrawerFoldersRaw(query: SupportSQLiteQuery): Flow<List<DrawerFolderModel>>

    fun drawerFolders(
        currentNoteFolderRelativePath: String,
        sortOrder: SortOrder,
    ): Flow<List<DrawerFolderModel>> {

        val (sortColumn, order) = when (sortOrder) {
            SortOrder.AZ -> "folderName" to "ASC"
            SortOrder.ZA -> "folderName" to "DESC"
            SortOrder.MostRecent -> "MAX(n.lastModifiedTimeMillis)" to "DESC"
            SortOrder.Oldest -> "MAX(n.lastModifiedTimeMillis)" to "ASC"
        }

        val sql = """
            WITH RECURSIVE tree(folderPath, rootPath) AS (
                SELECT f.relativePath, f.relativePath
                FROM NoteFolders AS f
                WHERE parentPath(f.relativePath) = ?
                UNION ALL
                SELECT f.relativePath, t.rootPath
                FROM NoteFolders AS f
                JOIN tree AS t ON parentPath(f.relativePath) = t.folderPath
            )
            SELECT t.rootPath AS relativePath,
                   f.id AS id,
                   COUNT(n.relativePath) as noteCount,
                   fullName(t.rootPath) as folderName
            FROM tree AS t
            JOIN NoteFolders AS f ON f.relativePath = t.rootPath
            LEFT JOIN Notes AS n ON n.parentPath = t.folderPath
            GROUP BY t.rootPath, f.id, folderName
            ORDER BY $sortColumn $order
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(currentNoteFolderRelativePath))
        return this.gridDrawerFoldersRaw(query)
    }

    @RawQuery(observedEntities = [Note::class, NoteFolder::class])
    fun noteFoldersRaw(query: SupportSQLiteQuery): Flow<List<NoteFolder>>

    // todo: use pages
    fun noteFolders(
        currentNoteFolderRelativePath: String,
    ): Flow<List<NoteFolder>> {

        val sql = """
            SELECT relativePath, id, fullName(relativePath) as folderName
            FROM NoteFolders
            WHERE parentPath(relativePath) = ?
            ORDER BY folderName ASC
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(currentNoteFolderRelativePath))
        return this.noteFoldersRaw(query)
    }

    data class Testing(
        val relativePath: String,
        val id: Int,
        val noteCount: Int,
    )

    @RawQuery
    fun debugQuery(query: SupportSQLiteQuery): List<Testing>

    fun testing() {

        val sql = """
            SELECT f.relativePath, f.id, COUNT(n.relativePath) as noteCount
            FROM NoteFolders AS f
            LEFT JOIN Notes AS n ON n.relativePath LIKE f.relativePath || '%'
            WHERE parentPath(f.relativePath) = ?
            GROUP BY f.relativePath
            ORDER BY MAX(n.lastModifiedTimeMillis) DESC
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(""))
        val results = this.debugQuery(query)

        Log.d("SQL_DEBUG", results.joinToString("\n"))
    }


    @Upsert
    suspend fun insertNoteFolder(noteFolder: NoteFolder)


    @Insert
    suspend fun insertFolders(folders: List<NoteFolder>)

    /**
     * Delete all notes inside the note folder, and the note folder
     */
    suspend fun deleteNoteFolder(noteFolder: NoteFolder) {
        internalDeleteNotesIn(noteFolder.relativePath + '/')
        internalDeleteNoteFolder(noteFolder)
    }

    /**
     * Private
     * Note: always add a '/' at the end of relativePath param
     */
    @Query("DELETE FROM Notes WHERE relativePath LIKE :relativePath || '%'")
    suspend fun internalDeleteNotesIn(relativePath: String)

    /**
     * Private
     */
    @Delete
    suspend fun internalDeleteNoteFolder(noteFolder: NoteFolder)

    @Upsert
    suspend fun insertNote(note: Note)

    @Insert
    suspend fun insertNotes(notes: List<Note>)

    @Upsert
    suspend fun upsertNotes(notes: List<Note>)

    @Delete
    suspend fun removeNote(note: Note)

    /**
     * Lightweight projection used by the incremental indexer: it only needs to
     * know the file system state of every already indexed note.
     */
    data class NoteIndexRow(
        val relativePath: String,
        val fsModifiedTimeMillis: Long,
        val sizeBytes: Long,
    )

    @Query("SELECT relativePath, fsModifiedTimeMillis, sizeBytes FROM Notes")
    suspend fun noteIndexRows(): List<NoteIndexRow>

    @Query("SELECT relativePath FROM NoteFolders")
    suspend fun folderPaths(): List<String>

    @Query("DELETE FROM Notes WHERE relativePath IN (:relativePaths)")
    suspend fun deleteNotesByPaths(relativePaths: List<String>)

    @Query("DELETE FROM NoteFolders WHERE relativePath IN (:relativePaths)")
    suspend fun deleteFoldersByPaths(relativePaths: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNoteFoldersIgnore(folders: List<NoteFolder>)

    /**
     * The grid lists the notes of the current folder *and* of its sub folders,
     * which is resolved through the folder tree. A note created in a folder
     * that is not indexed yet would be invisible, so every ancestor folder of
     * the given notes is created here.
     */
    @Transaction
    suspend fun ensureNoteFoldersFor(relativePaths: List<String>) {
        val knownFolders = folderPaths().toHashSet()
        val missing = mutableListOf<NoteFolder>()

        relativePaths.forEach { relativePath ->
            var parent = relativePath.substringBeforeLast("/", missingDelimiterValue = "")
            while (parent.isNotEmpty()) {
                if (knownFolders.add(parent)) {
                    missing.add(NoteFolder.new(parent))
                }
                parent = parent.substringBeforeLast("/", missingDelimiterValue = "")
            }
        }

        if (missing.isNotEmpty()) {
            insertNoteFoldersIgnore(missing)
        }
    }

    /**
     * Applies everything the incremental indexer found in one transaction, so
     * the database can never be left half updated.
     */
    @Transaction
    suspend fun applyIndexChanges(
        upsertedNotes: List<Note>,
        insertedFolders: List<NoteFolder>,
        deletedNotePaths: List<String>,
        deletedFolderPaths: List<String>,
    ) {
        if (upsertedNotes.isNotEmpty()) {
            upsertNotes(upsertedNotes)
        }
        if (insertedFolders.isNotEmpty()) {
            insertFolders(insertedFolders)
        }
        if (deletedNotePaths.isNotEmpty()) {
            deleteNotesByPaths(deletedNotePaths)
        }
        if (deletedFolderPaths.isNotEmpty()) {
            deleteFoldersByPaths(deletedFolderPaths)
        }
    }

    @Query("DELETE  FROM NoteFolders")
    suspend fun removeAllNoteFolder()

    @Query("DELETE  FROM Notes")
    suspend fun removeAllNote()

    suspend fun clearDatabase() {
        removeAllNoteFolder()
        removeAllNote()

    }
}

object Rank : SQLiteDatabase.Function {
    override fun callback(
        args: SQLiteDatabase.Function.Args?,
        result: SQLiteDatabase.Function.Result?
    ) {
        if (args == null || result == null) return

        val blob = args.getBlob(0) ?: return

        val buffer = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder())

        val phraseCount = buffer.int
        val columnCount = buffer.int

        var score = 0.0

        for (phrase in 0 until phraseCount) {
            for (column in 0 until columnCount) {

                val hitsThisRow = buffer.int
                buffer.int
                buffer.int

                if (hitsThisRow != 0) {
                    // relativePath column
                    if (column == 0) {
                        result.set(2.0)
                        return
                    }
                    // content column
                    else {
                        score = 1.0
                    }
                }
            }
        }

        result.set(score)
    }

}

object ParentPath : SQLiteDatabase.Function {
    override fun callback(
        args: SQLiteDatabase.Function.Args?,
        result: SQLiteDatabase.Function.Result?
    ) {
        if (args == null || result == null) return

        val path = args.getString(0) ?: return

        if (path == "") return

        result.set(path.substringBeforeLast("/", missingDelimiterValue = ""))
    }
}

object FullName : SQLiteDatabase.Function {
    override fun callback(
        args: SQLiteDatabase.Function.Args?,
        result: SQLiteDatabase.Function.Result?
    ) {
        if (args == null || result == null) return

        val path = args.getString(0) ?: return

        result.set(path.substringAfterLast("/"))
    }
}