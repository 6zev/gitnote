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
import io.github.wiiznokes.gitnote.manager.noteNameKey
import io.github.wiiznokes.gitnote.manager.notePathKey
import io.github.wiiznokes.gitnote.manager.DerivedNoteIndex
import io.github.wiiznokes.gitnote.manager.parseDerivedNoteIndex
import io.github.wiiznokes.gitnote.manager.resolveRelativeDestination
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

/**
 * How much note content a grid/list page carries. Cards render at most
 * ~900 chars (see NOTE_PREVIEW_MAX_CHARS); the margin covers frontmatter
 * and link syntax that preprocessing strips. Loading the full content of
 * every note in the page (notes can be 2 MB) made fast scrolling allocate
 * megabytes per page. The editor fetches the full note when one is opened.
 */
internal const val GRID_NOTE_PREVIEW_CHARS = 1201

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
                            insertNotesIndexed(notes)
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

        insertNotesIndexed(notes)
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

    @Query("SELECT relativePath FROM Notes WHERE relativePath IN (:relativePaths)")
    suspend fun existingNotePaths(relativePaths: List<String>): List<String>

    @RawQuery(observedEntities = [Note::class])
    fun gridNotesRaw(query: SupportSQLiteQuery): PagingSource<Int, GridNote>

    fun gridNotes(
        currentNoteFolderRelativePath: String,
        sortOrder: SortOrder,
        previewLimit: Int? = GRID_NOTE_PREVIEW_CHARS,
        pinnedPaths: List<String> = emptyList(),
    ): PagingSource<Int, GridNote> {
        val columns = gridNoteColumns(previewLimit)
        val (pinnedOrder, pinnedArgs) = pinnedOrderClause(pinnedPaths)
        // At the root every note matches: skip the descendant-folder CTE
        // entirely instead of materializing the whole folder tree per page.
        val (cte, where, folderArgs) = descendantFolderClause(currentNoteFolderRelativePath)
        val sql = """
            $cte
            SELECT $columns
            FROM Notes
            $where
            ORDER BY $pinnedOrder${gridSortColumn(sortOrder)}
        """.trimIndent()
        return gridNotesRaw(
            SimpleSQLiteQuery(sql, (folderArgs + pinnedArgs).toTypedArray())
        )
    }

    fun gridNotesWithQuery(
        currentNoteFolderRelativePath: String,
        sortOrder: SortOrder,
        query: String,
        previewLimit: Int? = GRID_NOTE_PREVIEW_CHARS,
        pinnedPaths: List<String> = emptyList(),
    ): PagingSource<Int, GridNote> {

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

        val columns = gridNoteColumns(previewLimit)
        val (pinnedOrder, pinnedArgs) = pinnedOrderClause(pinnedPaths)
        val (cte, where, folderArgs) = descendantFolderClause(currentNoteFolderRelativePath)
        val folderCondition = if (where.isEmpty()) "" else "Notes.parentPath IN (SELECT folderPath FROM descendant_folders) AND"
        val sql = """
            $cte
            SELECT $columns, rank(matchinfo(NotesFts, 'pcx')) AS score
            FROM Notes
            JOIN NotesFts ON NotesFts.rowid = Notes.rowid
            WHERE
                $folderCondition
                NotesFts MATCH ?
            ORDER BY score DESC, $pinnedOrder${gridSortColumn(sortOrder)}
        """.trimIndent()

        return gridNotesRaw(
            SimpleSQLiteQuery(
                sql,
                (folderArgs + ftsEscape(query) + pinnedArgs).toTypedArray(),
            )
        )
    }


    /**
     * Notes carrying [tag] (or a nested tag below it, `tag/child`), across
     * the whole repository: tags are global, unlike the folder browser.
     * A non-empty [query] additionally filters through the FTS index.
     *
     * Driven from the NoteTags covering index (tag, notePath) with an
     * indexable range for nested tags instead of a correlated EXISTS with
     * a LIKE per candidate note.
     */
    fun gridNotesByTag(
        tag: String,
        sortOrder: SortOrder,
        query: String,
        previewLimit: Int? = GRID_NOTE_PREVIEW_CHARS,
        pinnedPaths: List<String> = emptyList(),
    ): PagingSource<Int, GridNote> {
        val tagJoin = """
            JOIN (
                SELECT DISTINCT notePath FROM NoteTags
                WHERE tag = ?
                   OR (tag >= ? || '/' AND tag < ? || '0')
            ) AS tagged ON tagged.notePath = Notes.relativePath
        """.trimIndent()

        val columns = gridNoteColumns(previewLimit)
        val (pinnedOrder, pinnedArgs) = pinnedOrderClause(pinnedPaths)
        return if (query.isEmpty()) {
            val sql = """
                SELECT $columns
                FROM Notes
                $tagJoin
                ORDER BY $pinnedOrder${gridSortColumn(sortOrder)}
            """.trimIndent()
            gridNotesRaw(
                SimpleSQLiteQuery(sql, (listOf<Any>(tag, tag, tag) + pinnedArgs).toTypedArray())
            )
        } else {
            val sql = """
                SELECT $columns, rank(matchinfo(NotesFts, 'pcx')) AS score
                FROM Notes
                $tagJoin
                JOIN NotesFts ON NotesFts.rowid = Notes.rowid
                WHERE NotesFts MATCH ?
                ORDER BY score DESC, $pinnedOrder${gridSortColumn(sortOrder)}
            """.trimIndent()
            gridNotesRaw(
                SimpleSQLiteQuery(
                    sql,
                    (listOf<Any>(
                        tag, tag, tag,
                        "\"${query.replace("\"", "\"\"")}\" *",
                    ) + pinnedArgs).toTypedArray(),
                )
            )
        }
    }

    data class TagCount(
        val tag: String,
        val noteCount: Int,
    )

    /** Every indexed tag with its note count, for the drawer. */
    @Query(
        """
        SELECT tag, COUNT(DISTINCT notePath) AS noteCount
        FROM NoteTags
        GROUP BY tag
        ORDER BY tag ASC
        """
    )
    fun tagCounts(): Flow<List<TagCount>>

    /** Note paths with this lowercase name key (wikilink candidates). */
    @Query("SELECT relativePath FROM Notes WHERE nameLower = :nameLower")
    suspend fun notePathsByNameLower(nameLower: String): List<String>

    data class NoteNameSuggestion(
        val relativePath: String,
        val fileName: String,
        /** How many notes share this name key (path needed to disambiguate). */
        val nameCount: Int,
    )

    /** Wikilink autocomplete: name/path contains [query], best names first. */
    @Query(
        """
        SELECT relativePath, fileName,
               (SELECT COUNT(*) FROM Notes AS dup
                WHERE dup.nameLower = Notes.nameLower) AS nameCount
        FROM Notes
        WHERE nameLower LIKE '%' || :query || '%'
           OR pathLower LIKE '%' || :query || '%'
        ORDER BY
            CASE WHEN nameLower LIKE :query || '%' THEN 0 ELSE 1 END,
            length(relativePath) ASC,
            relativePath ASC
        LIMIT :limit
        """
    )
    suspend fun searchNotesByName(
        query: String,
        limit: Int = 8,
    ): List<NoteNameSuggestion>

    /** Outgoing links that may point at a note with this name/path key. */
    @Query(
        """
        SELECT * FROM NoteLinks
        WHERE targetName = :nameKey OR targetHint = :pathKey
        """
    )
    suspend fun linksTargeting(nameKey: String, pathKey: String): List<NoteLink>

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
                WHERE f.parentPath = ?
                UNION ALL
                SELECT f.relativePath, t.rootPath
                FROM NoteFolders AS f
                JOIN tree AS t ON f.parentPath = t.folderPath
            )
            SELECT t.rootPath AS relativePath,
                   f.id AS id,
                   f.parentPath AS parentPath,
                   f.folderName AS folderName,
                   COUNT(n.relativePath) as noteCount
            FROM tree AS t
            JOIN NoteFolders AS f ON f.relativePath = t.rootPath
            LEFT JOIN Notes AS n ON n.parentPath = t.folderPath
            GROUP BY t.rootPath, f.id, f.parentPath, f.folderName
            ORDER BY $sortColumn $order
        """.trimIndent()

        val query = SimpleSQLiteQuery(sql, arrayOf(currentNoteFolderRelativePath))
        return this.gridDrawerFoldersRaw(query)
    }

    @RawQuery(observedEntities = [NoteFolder::class])
    fun noteFoldersRaw(query: SupportSQLiteQuery): Flow<List<NoteFolder>>

    // todo: use pages
    fun noteFolders(
        currentNoteFolderRelativePath: String,
    ): Flow<List<NoteFolder>> {

        val sql = """
            SELECT relativePath, id, parentPath, folderName
            FROM NoteFolders
            WHERE parentPath = ?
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
            WHERE f.parentPath = ?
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
    @Transaction
    suspend fun deleteNoteFolder(noteFolder: NoteFolder) {
        val prefix = noteFolder.relativePath + '/'
        internalDeleteTagsIn(prefix)
        internalDeleteLinksIn(prefix)
        internalDeleteNotesIn(prefix)
        internalDeleteSubFoldersIn(prefix)
        internalDeleteNoteFolder(noteFolder)
    }

    /**
     * Private
     * Note: always add a '/' at the end of relativePath param
     */
    // substr equality, not LIKE: '%'/'_' in a folder name are wildcards
    @Query("DELETE FROM Notes WHERE substr(relativePath, 1, length(:relativePath)) = :relativePath")
    suspend fun internalDeleteNotesIn(relativePath: String)

    @Query("DELETE FROM NoteTags WHERE substr(notePath, 1, length(:relativePath)) = :relativePath")
    suspend fun internalDeleteTagsIn(relativePath: String)

    @Query("DELETE FROM NoteLinks WHERE substr(sourcePath, 1, length(:relativePath)) = :relativePath")
    suspend fun internalDeleteLinksIn(relativePath: String)

    @Query("DELETE FROM NoteFolders WHERE substr(relativePath, 1, length(:relativePath)) = :relativePath")
    suspend fun internalDeleteSubFoldersIn(relativePath: String)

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

    /* ------------------------------------------------------------------ */
    /*  derived link/tag index                                             */
    /* ------------------------------------------------------------------ */

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNoteTags(tags: List<NoteTag>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNoteLinks(links: List<NoteLink>)

    @Query("DELETE FROM NoteTags WHERE notePath IN (:notePaths)")
    suspend fun deleteTagsOfNotes(notePaths: List<String>)

    @Query("DELETE FROM NoteLinks WHERE sourcePath IN (:notePaths)")
    suspend fun deleteLinksOfNotes(notePaths: List<String>)

    /**
     * Insert/update notes together with their derived rows (tags, outgoing
     * links, first image) in one transaction, so the index can never show
     * links/tags of a previous version of a note.
     */
    @Transaction
    suspend fun upsertNotesIndexed(notes: List<Note>) {
        if (notes.isEmpty()) return
        // one parse per markdown note for tags + links + first image
        val derived = notes.map { note ->
            if (note.isMarkdownForIndex()) {
                parseDerivedNoteIndex(note.relativePath, note.content)
            } else {
                null
            }
        }
        val prepared = notes.mapIndexed { index, note ->
            note.withDerivedIndex(derived[index]?.firstImagePath)
        }
        upsertNotes(prepared)
        val paths = prepared.map { it.relativePath }
        // sqlite variable limit: chunk the IN lists like the batches above
        paths.chunked(400).forEach { chunk ->
            deleteTagsOfNotes(chunk)
            deleteLinksOfNotes(chunk)
        }
        val tags = prepared.flatMapIndexed { index, note ->
            derived[index]?.tags.orEmpty().map { NoteTag(note.relativePath, it) }
        }
        if (tags.isNotEmpty()) insertNoteTags(tags)
        val links = prepared.flatMapIndexed { index, note ->
            derived[index]?.let { derivedLinks(note, it) }.orEmpty()
        }
        if (links.isNotEmpty()) insertNoteLinks(links)
    }

    @Transaction
    suspend fun insertNotesIndexed(notes: List<Note>) = upsertNotesIndexed(notes)

    @Transaction
    suspend fun insertNoteIndexed(note: Note) = upsertNotesIndexed(listOf(note))

    @Transaction
    suspend fun removeNoteIndexed(note: Note) {
        deleteTagsOfNotes(listOf(note.relativePath))
        deleteLinksOfNotes(listOf(note.relativePath))
        removeNote(note)
    }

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
        // INSERT OR IGNORE the ancestors directly: loading every folder
        // path in the repository to diff against a handful of ancestors
        // made every save/create/share O(folders).
        val ancestors = LinkedHashSet<String>()
        ancestors.add("")
        relativePaths.forEach { relativePath ->
            var parent = relativePath.substringBeforeLast("/", missingDelimiterValue = "")
            while (parent.isNotEmpty()) {
                ancestors.add(parent)
                parent = parent.substringBeforeLast("/", missingDelimiterValue = "")
            }
        }
        insertNoteFoldersIgnore(ancestors.map { NoteFolder.new(it) })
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
            upsertNotesIndexed(upsertedNotes)
        }
        if (insertedFolders.isNotEmpty()) {
            insertFolders(insertedFolders)
        }
        if (deletedNotePaths.isNotEmpty()) {
            deletedNotePaths.chunked(400).forEach { chunk ->
                deleteTagsOfNotes(chunk)
                deleteLinksOfNotes(chunk)
                deleteNotesByPaths(chunk)
            }
        }
        if (deletedFolderPaths.isNotEmpty()) {
            deleteFoldersByPaths(deletedFolderPaths)
        }
    }

    @Query("DELETE  FROM NoteFolders")
    suspend fun removeAllNoteFolder()

    @Query("DELETE  FROM Notes")
    suspend fun removeAllNote()

    @Query("DELETE FROM NoteTags")
    suspend fun removeAllNoteTags()

    @Query("DELETE FROM NoteLinks")
    suspend fun removeAllNoteLinks()

    @Transaction
    suspend fun clearDatabase() {
        removeAllNoteTags()
        removeAllNoteLinks()
        removeAllNoteFolder()
        removeAllNote()
    }
}

/** Only markdown notes carry wikilinks/tags; code files must not be scanned. */
private fun Note.isMarkdownForIndex(): Boolean {
    val extension = relativePath.substringAfterLast('.', missingDelimiterValue = "")
    return extension.equals("md", ignoreCase = true) ||
        extension.equals("markdown", ignoreCase = true)
}

private fun Note.withDerivedIndex(firstImage: String?): Note = copy(
    nameLower = noteNameKey(relativePath),
    firstImagePath = firstImage.orEmpty(),
    preview = content.take(GRID_NOTE_PREVIEW_CHARS),
    pathLower = relativePath.lowercase(),
)

private fun derivedLinks(note: Note, derived: DerivedNoteIndex): List<NoteLink> {
    val links = mutableListOf<NoteLink>()
    for (link in derived.wikiLinks) {
        if (link.embed) continue
        if (link.target.isEmpty()) continue
        links.add(
            NoteLink(
                sourcePath = note.relativePath,
                rawTarget = link.target,
                targetName = link.targetNameKey,
                targetHint = link.targetHintKey,
            )
        )
    }
    // relative markdown links to other notes count for backlinks too
    for (reference in derived.references) {
        if (reference.isImage) continue
        val resolved = resolveRelativeDestination(note.relativePath, reference.destination)
            ?: continue
        val extension = resolved.substringAfterLast('.', missingDelimiterValue = "")
        if (!extension.equals("md", ignoreCase = true) &&
            !extension.equals("markdown", ignoreCase = true)
        ) {
            continue
        }
        links.add(
            NoteLink(
                sourcePath = note.relativePath,
                rawTarget = resolved,
                targetName = noteNameKey(resolved),
                targetHint = notePathKey(resolved),
            )
        )
    }
    return links.distinctBy { it.rawTarget }
}

private fun gridSortColumn(sortOrder: SortOrder): String {
    // relativePath tiebreaker: equal names/timestamps otherwise make page
    // boundaries unstable (duplicated or skipped cards while scrolling)
    val column = when (sortOrder) {
        SortOrder.AZ -> "Notes.fileName ASC"
        SortOrder.ZA -> "Notes.fileName DESC"
        SortOrder.MostRecent -> "Notes.lastModifiedTimeMillis DESC"
        SortOrder.Oldest -> "Notes.lastModifiedTimeMillis ASC"
    }
    return "$column, Notes.relativePath ASC"
}

/**
 * ORDER BY prefix floating pinned notes first, with its bind args. Pinned
 * paths live in preferences (device-local, works for every extension,
 * no commit noise); injecting them as a CASE keeps paging in SQL so a
 * pinned note beyond page 1 still floats up.
 */
private fun pinnedOrderClause(pinnedPaths: List<String>): Pair<String, List<Any>> {
    val pinned = pinnedPaths.distinct().take(200)
    if (pinned.isEmpty()) return "" to emptyList()
    val placeholders = pinned.joinToString(",") { "?" }
    return "CASE WHEN Notes.relativePath IN ($placeholders) THEN 0 ELSE 1 END, " to
        pinned.map { it as Any }
}

/**
 * Recursive descendant-folder CTE for [folder], or empty clauses at the
 * root where every note matches. Returns (cte, where, args); the search
 * query reuses the CTE with its own condition.
 */
private fun descendantFolderClause(
    folder: String,
): Triple<String, String, List<Any>> {
    if (folder.isEmpty()) return Triple("", "", emptyList())
    val cte = """
        WITH RECURSIVE descendant_folders(folderPath) AS (
            SELECT ?
            UNION ALL
            SELECT f.relativePath
            FROM NoteFolders AS f
            JOIN descendant_folders AS d ON f.parentPath = d.folderPath
        )
    """.trimIndent()
    val where = "WHERE Notes.parentPath IN (SELECT folderPath FROM descendant_folders)"
    return Triple(cte, where, listOf(folder))
}

/**
 * The columns a grid/list card needs. [previewLimit] null = full content
 * (full-height card setting); otherwise the stored preview column is
 * aliased as content, so a page load never touches the overflow pages of
 * large note rows.
 *
 * `isUnique` used to be a window COUNT over the whole matching set, which
 * forced SQLite to materialize and sort every matching note before it
 * could return the first page; an indexed NOT EXISTS per returned row is
 * bounded by the page size. A name duplicated anywhere in the repository
 * now counts as not unique, so the card shows the path to disambiguate.
 */
private fun gridNoteColumns(previewLimit: Int?): String {
    val content = if (previewLimit == null) {
        "Notes.content AS content"
    } else {
        "Notes.preview AS content"
    }
    return """
        Notes.relativePath AS relativePath,
        $content,
        Notes.lastModifiedTimeMillis AS lastModifiedTimeMillis,
        Notes.id AS id,
        Notes.parentPath AS parentPath,
        Notes.fileName AS fileName,
        Notes.fsModifiedTimeMillis AS fsModifiedTimeMillis,
        Notes.sizeBytes AS sizeBytes,
        Notes.nameLower AS nameLower,
        Notes.firstImagePath AS firstImagePath,
        Notes.preview AS preview,
        Notes.pathLower AS pathLower,
        CASE WHEN NOT EXISTS (
            SELECT 1 FROM Notes AS duplicate
            WHERE duplicate.fileName = Notes.fileName
              AND duplicate.relativePath <> Notes.relativePath
        ) THEN 1 ELSE 0 END AS isUnique
    """.trimIndent()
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
