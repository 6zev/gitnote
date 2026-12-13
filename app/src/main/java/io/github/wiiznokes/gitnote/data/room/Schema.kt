package io.github.wiiznokes.gitnote.data.room

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import io.github.wiiznokes.gitnote.BuildConfig
import io.github.wiiznokes.gitnote.data.platform.NodeFs
import io.github.wiiznokes.gitnote.data.removeFirstAndLastSlash
import io.github.wiiznokes.gitnote.data.requireNotEndOrStartWithSlash
import io.github.wiiznokes.gitnote.ui.model.FileExtension
import kotlinx.parcelize.Parcelize
import java.io.Serializable
import java.time.Instant


private const val TAG = "DatabaseSchema"


/** Parent of a folder path; null for the root folder itself. */
internal fun folderParentPath(relativePath: String): String? =
    if (relativePath.isEmpty()) {
        null
    } else {
        relativePath.substringBeforeLast("/", missingDelimiterValue = "")
    }

@Entity(
    tableName = "NoteFolders",
    primaryKeys = ["relativePath"],
    indices = [
        // the recursive descendant-folder CTE joins on parentPath for
        // every grid page; without a stored, indexed column it called a
        // custom SQL function on every folder row, every time
        Index(value = ["parentPath"]),
    ],
)
data class NoteFolder(
    val relativePath: String,
    val id: Int,
    /** Parent folder path, null for the root (so it never matches a join). */
    val parentPath: String? = folderParentPath(relativePath),
    /** Last path segment, stored so drawer sorting needs no SQL function. */
    val folderName: String = relativePath.substringAfterLast("/"),
) {

    companion object {
        fun new(
            relativePath: String,
            id: Int = RepoDatabase.generateUid()
        ): NoteFolder {
            val clean = removeFirstAndLastSlash(relativePath)
            return NoteFolder(
                relativePath = clean,
                id = id,
                parentPath = folderParentPath(clean),
                folderName = clean.substringAfterLast("/"),
            )
        }
    }

    init {
        if (BuildConfig.DEBUG) {
            requireNotEndOrStartWithSlash(relativePath)
            requireNotEndOrStartWithSlash(fullName())
        }
    }

    fun fullName(): String {
        return relativePath.substringAfterLast("/")
    }

    fun toFolderFs(rootPath: String): NodeFs.Folder {
        return NodeFs.Folder.fromPath(rootPath, relativePath)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        return id == (other as NoteFolder).id
    }

    override fun hashCode(): Int = id
}

@Entity(
    tableName = "Notes",
    primaryKeys = ["relativePath"],
    indices = [
        Index(value = ["parentPath", "fileName"]),
        Index(value = ["parentPath", "lastModifiedTimeMillis"]),
        Index(value = ["nameLower"]),
        // grid ordering + the duplicate-name check: without these every
        // page load sorted/scanned the whole matching set, which is what
        // made fast scrolling stutter once the repository grew
        Index(value = ["fileName"]),
        Index(value = ["lastModifiedTimeMillis"]),
    ],
)
@Parcelize
data class Note(
    val relativePath: String,
    val content: String,
    val lastModifiedTimeMillis: Long,
    val id: Int,
    /**
     * Cached, denormalized path parts. They are stored in the table so the
     * grid queries can use an index instead of calling a sql function on
     * every row (and instead of a `LIKE 'path%'` scan).
     */
    val parentPath: String = relativePath.substringBeforeLast("/", missingDelimiterValue = ""),
    val fileName: String = relativePath.substringAfterLast("/"),
    /**
     * File system mtime, used by the incremental indexer to know if the
     * content of the note must be read again. 0 = unknown (will be read).
     */
    val fsModifiedTimeMillis: Long = 0L,
    /**
     * File size in bytes, -1 = unknown (will be read).
     */
    val sizeBytes: Long = -1L,
    /**
     * Lowercase name without extension: the wikilink resolution key, indexed
     * so `[[Name]]` and backlink lookups do not scan every note.
     */
    val nameLower: String = relativePath.substringAfterLast("/")
        .substringBeforeLast('.', missingDelimiterValue = relativePath.substringAfterLast('/'))
        .lowercase(),
    /**
     * Repository-relative path of the first local image referenced by the
     * note ("" = none), computed when the note is indexed so grid/list
     * thumbnails never parse the content.
     */
    val firstImagePath: String = "",
    /**
     * First [GRID_NOTE_PREVIEW_CHARS] chars of the content, stored in its
     * own column: grid pages used `substr(content, 1, 1201)`, but SQLite
     * still has to walk the overflow pages of a large note row to reach
     * the start of its content. A small preview column keeps page loads
     * off the big rows entirely.
     */
    val preview: String = content.take(GRID_NOTE_PREVIEW_CHARS),
    /** Lowercase full path, for wikilink autocomplete without lower(). */
    val pathLower: String = relativePath.lowercase(),
) : Parcelable, Serializable {

    companion object {
        fun new(
            relativePath: String,
            content: String = "",
            lastModifiedTimeMillis: Long = Instant.now().toEpochMilli(),
            id: Int = RepoDatabase.generateUid(),
            fsModifiedTimeMillis: Long = 0L,
            sizeBytes: Long = -1L,
        ): Note {
            val cleanRelativePath = removeFirstAndLastSlash(relativePath)
            return Note(
                relativePath = cleanRelativePath,
                content = content,
                lastModifiedTimeMillis = lastModifiedTimeMillis,
                id = id,
                parentPath = cleanRelativePath.substringBeforeLast("/", missingDelimiterValue = ""),
                fileName = cleanRelativePath.substringAfterLast("/"),
                fsModifiedTimeMillis = fsModifiedTimeMillis,
                sizeBytes = sizeBytes,
                nameLower = cleanRelativePath.substringAfterLast("/")
                    .substringBeforeLast(
                        '.',
                        missingDelimiterValue = cleanRelativePath.substringAfterLast('/')
                    )
                    .lowercase(),
                preview = content.take(GRID_NOTE_PREVIEW_CHARS),
                pathLower = cleanRelativePath.lowercase(),
            )
        }
    }

    fun fullName(): String {
        return relativePath.substringAfterLast("/")
    }

    /**
     * Named `parentFolderPath` and not `parentPath` because the entity already
     * exposes a `parentPath` column: room would see two candidate getters for
     * the same property.
     */
    fun parentFolderPath(): String {
        return relativePath.substringBeforeLast("/", missingDelimiterValue = "")
    }

    fun fileExtension(): FileExtension {
        return relativePath.substringAfterLast(".", missingDelimiterValue = "")
            .let { FileExtension.match(it) }
    }

    fun nameWithoutExtension(): String {
        val fullName = fullName()
        return fullName.substring(
            startIndex = 0,
            endIndex = fullName.length - (fileExtension().text.length + 1)
        )
    }

    init {
        if (BuildConfig.DEBUG) {
            require(relativePath.isNotEmpty())
            requireNotEndOrStartWithSlash(relativePath)
            requireNotEndOrStartWithSlash(parentFolderPath())
            requireNotEndOrStartWithSlash(fullName())
            requireNotEndOrStartWithSlash(nameWithoutExtension())
        }
    }

    fun toFileFs(rootPath: String): NodeFs.File {
        return NodeFs.File.fromPath(rootPath, relativePath)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        return id == (other as Note).id
    }

    override fun hashCode(): Int = id
}

@Fts4(
    contentEntity = Note::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "NotesFts")
data class NoteFts(
    val relativePath: String,
    val content: String
)

/**
 * One tag of one note, derived from the note content (inline `#tag` and
 * frontmatter) by the indexer. [tag] is normalized: lowercase, no `#`,
 * nested tags kept whole (`parent/child`).
 */
@Entity(
    tableName = "NoteTags",
    primaryKeys = ["notePath", "tag"],
    // covering: tag filter + tag counts read (tag, notePath) only
    indices = [Index(value = ["tag", "notePath"])],
)
data class NoteTag(
    val notePath: String,
    val tag: String,
)

/**
 * One outgoing wikilink (or relative markdown link to a note) of one note,
 * derived from the content by the indexer. The target is stored unresolved
 * ([targetName] = lowercase name key, [targetHint] = lowercase path key
 * when the author wrote a folder) and resolved at query time, so renaming
 * the target note updates backlinks without re-indexing every source.
 */
@Entity(
    tableName = "NoteLinks",
    primaryKeys = ["sourcePath", "rawTarget"],
    indices = [
        Index(value = ["targetName"]),
        Index(value = ["targetHint"]),
    ],
)
data class NoteLink(
    val sourcePath: String,
    val rawTarget: String,
    val targetName: String,
    val targetHint: String?,
)