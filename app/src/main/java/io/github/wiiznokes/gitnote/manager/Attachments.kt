package io.github.wiiznokes.gitnote.manager

import java.io.File
import java.security.MessageDigest

/**
 * Pure + filesystem logic for note attachments (package C): where files are
 * stored inside the repository, how they are named, deduplicated and
 * referenced from markdown. Android-specific copying from content URIs
 * lives in [AttachmentImporter].
 */

const val DEFAULT_ASSETS_FOLDER = "assets"

/** Files bigger than this need an explicit confirmation before attaching. */
const val LARGE_ATTACHMENT_BYTES = 25L * 1024 * 1024

/** Hard cap for a single shared/attached file, to protect the git repo. */
const val MAX_ATTACHMENT_BYTES = 200L * 1024 * 1024

/** One file waiting to be attached, already copied to a local file. */
data class AttachmentSource(
    /** Local file holding the bytes (staging copy or the original). */
    val file: File,
    /** Original display name, untrusted: always sanitized before use. */
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
)

/** An attachment stored inside the repository. */
data class StoredAttachment(
    /** Repository-relative path, e.g. `assets/photo.jpg`. */
    val relativePath: String,
    val isImage: Boolean,
    /** True when an identical file already existed and was reused. */
    val deduplicated: Boolean,
)

/**
 * Safe attachment file name from an untrusted display name: path separators
 * and illegal characters are removed, the extension is kept (or derived
 * from the mime type), and an empty result falls back to `attachment`.
 */
fun sanitizeAttachmentName(displayName: String?, mimeType: String?): String {
    val rawName = displayName.orEmpty()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()
    val rawBase = rawName.substringBeforeLast('.', missingDelimiterValue = rawName)
    var extension = rawName.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
        .filter { it.isLetterOrDigit() }
        .take(10)
    if (extension.isEmpty()) {
        extension = extensionForMimeType(mimeType)
    }
    val base = sanitizeNoteTitle(rawBase, fallback = "attachment")
    return if (extension.isEmpty()) base else "$base.$extension"
}

fun extensionForMimeType(mimeType: String?): String = when (mimeType?.lowercase()) {
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    "image/gif" -> "gif"
    "image/webp" -> "webp"
    "image/bmp" -> "bmp"
    "image/svg+xml" -> "svg"
    "image/avif" -> "avif"
    "image/heic" -> "heic"
    "image/heif" -> "heif"
    "application/pdf" -> "pdf"
    "text/plain" -> "txt"
    "text/markdown" -> "md"
    "application/zip" -> "zip"
    "audio/mpeg" -> "mp3"
    "audio/ogg" -> "ogg"
    "audio/wav", "audio/x-wav" -> "wav"
    "video/mp4" -> "mp4"
    "video/webm" -> "webm"
    else -> ""
}

fun mimeTypeForFileName(name: String): String =
    when (name.substringAfterLast('.', missingDelimiterValue = "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "zip" -> "application/zip"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "application/octet-stream"
    }

/**
 * Markdown destination for [targetPath] (repository-relative) as written in
 * a note living in [noteFolder] ("" = repository root): `../` segments as
 * needed, so the link also works in desktop editors and Obsidian.
 */
fun relativeDestination(noteFolder: String, targetPath: String): String {
    val from = noteFolder.trim('/').split('/').filter { it.isNotEmpty() }
    val to = targetPath.trim('/').split('/').filter { it.isNotEmpty() }
    var common = 0
    while (common < from.size && common < to.size - 1 &&
        from[common].equals(to[common], ignoreCase = true)
    ) {
        common++
    }
    val ups = List(from.size - common) { ".." }
    return (ups + to.drop(common)).joinToString("/")
}

/**
 * Markdown snippet referencing [stored] from a note in [noteFolder].
 * Images embed, other files link. The destination uses the `<...>` form
 * when it contains characters that would break the plain form.
 */
fun attachmentMarkdown(noteFolder: String, stored: StoredAttachment): String {
    val destination = relativeDestination(noteFolder, stored.relativePath)
    val safeDestination = if (destination.any { it.isWhitespace() || it == '(' || it == ')' }) {
        "<$destination>"
    } else {
        destination
    }
    val label = stored.relativePath.substringAfterLast('/')
    return if (stored.isImage) {
        "![$label]($safeDestination)"
    } else {
        "[$label]($safeDestination)"
    }
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Copy [source] into `<repo>/<assetsFolder>/`, deduplicating by content:
 * when a file with the same size and SHA-256 already exists in the assets
 * folder it is reused instead of storing the bytes twice. A name taken by
 * different content gets a `(2)`, `(3)`... suffix, compared
 * case-insensitively so the repo also checks out on Windows/macOS.
 *
 * The copy goes through a temp file + rename so a crash cannot leave a
 * truncated attachment under its final name.
 */
fun storeAttachment(
    repoPath: String,
    assetsFolder: String,
    source: AttachmentSource,
): StoredAttachment {
    val folder = validateRelativeFolder(assetsFolder) ?: DEFAULT_ASSETS_FOLDER
    val assetsDir = if (folder.isEmpty()) File(repoPath) else File(repoPath, folder)
    assetsDir.mkdirs()

    val existing = assetsDir.listFiles()?.filter { it.isFile }.orEmpty()

    // dedup: only hash files that could possibly be identical
    val sameSize = existing.filter { it.length() == source.file.length() }
    if (sameSize.isNotEmpty()) {
        val sourceHash = sha256Hex(source.file)
        sameSize.firstOrNull { sha256Hex(it) == sourceHash }?.let { duplicate ->
            val relative = if (folder.isEmpty()) duplicate.name else "$folder/${duplicate.name}"
            return StoredAttachment(
                relativePath = relative,
                isImage = isImageFileName(duplicate.name),
                deduplicated = true,
            )
        }
    }

    val wantedName = sanitizeAttachmentName(source.displayName, source.mimeType)
    val base = wantedName.substringBeforeLast('.', missingDelimiterValue = wantedName)
    val extension = wantedName.substringAfterLast('.', missingDelimiterValue = "")
    val takenLower = existing.mapTo(HashSet()) { it.name.lowercase() }

    var candidate = wantedName
    var suffix = 2
    while (candidate.lowercase() in takenLower) {
        candidate = if (extension.isEmpty()) {
            "$base ($suffix)"
        } else {
            "$base ($suffix).$extension"
        }
        suffix++
    }

    val target = File(assetsDir, candidate)
    val temp = File(assetsDir, ".gitnote-attach-${System.nanoTime()}.tmp")
    try {
        source.file.inputStream().use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        }
        if (!temp.renameTo(target)) {
            // same-filesystem rename should work; fall back to a copy
            temp.copyTo(target, overwrite = false)
            temp.delete()
        }
    } catch (e: Exception) {
        temp.delete()
        throw e
    }

    val relative = if (folder.isEmpty()) candidate else "$folder/$candidate"
    return StoredAttachment(
        relativePath = relative,
        isImage = isImageFileName(candidate),
        deduplicated = false,
    )
}
