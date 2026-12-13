package io.github.wiiznokes.gitnote.manager

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * Pure logic behind the quick-capture entry points (home-screen widget,
 * share intent, daily note). Kept free of Android types so it can be unit
 * tested on the JVM.
 */

const val DEFAULT_INBOX_FOLDER = "Inbox"
const val DEFAULT_DAILY_FOLDER = "Daily"
const val DEFAULT_DAILY_TEMPLATE = "# {{date}}\n\n"

/** Longest file name (without extension) a shared note may get. */
private const val MAX_TITLE_LENGTH = 80

private val ILLEGAL_FILE_NAME_CHARS = charArrayOf(
    '/', '\\', '?', '*', ':', '|', '"', '<', '>', '`',
)

/**
 * Validate and normalize a user configured folder inside the repository.
 *
 * Returns the normalized relative path ("" for the repository root), or null
 * when the input is not a safe relative folder: absolute paths, `..` / `.`
 * segments (path traversal), the `.git` directory and characters that are
 * illegal in file names are all rejected.
 */
fun validateRelativeFolder(input: String): String? {
    val trimmed = input.trim().replace('\\', '/')
    if (trimmed.isEmpty()) return ""
    // absolute path or windows drive: never inside the repository
    if (trimmed.startsWith("/")) return null
    if (trimmed.length >= 2 && trimmed[1] == ':' && trimmed[0].isLetter()) return null

    val segments = trimmed.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return ""
    for (segment in segments) {
        if (segment == "." || segment == "..") return null
        if (segment.equals(".git", ignoreCase = true)) return null
        if (segment.isBlank()) return null
        if (segment.any { it in ILLEGAL_FILE_NAME_CHARS || it.isISOControl() }) return null
        // a trailing dot or space is silently dropped by some filesystems,
        // which would make the folder on disk differ from the setting
        if (segment.endsWith('.') || segment.endsWith(' ')) return null
    }
    return segments.joinToString("/")
}

/**
 * Turn arbitrary text into a safe file name (without extension): illegal
 * characters become spaces, whitespace is collapsed and the result is
 * truncated. [fallback] is used when nothing usable remains.
 */
fun sanitizeNoteTitle(raw: String?, fallback: String): String {
    val cleaned = raw.orEmpty()
        .map { ch ->
            if (ch in ILLEGAL_FILE_NAME_CHARS || ch.isISOControl()) ' ' else ch
        }
        .joinToString("")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('.', ' ')
    if (cleaned.isEmpty()) return fallback
    if (cleaned.length <= MAX_TITLE_LENGTH) return cleaned
    // do not cut in the middle of a surrogate pair
    var end = MAX_TITLE_LENGTH
    if (cleaned[end - 1].isHighSurrogate()) end -= 1
    return cleaned.substring(0, end).trim().trim('.', ' ').ifEmpty { fallback }
}

private val URL_REGEX = Regex("""https?://[^\s<>"']+""")

/** First URL contained in [text], without trailing sentence punctuation. */
fun firstUrlIn(text: String): String? =
    URL_REGEX.find(text)?.value?.trimEnd('.', ',', ';', ')', ']', '}', '!', '?')

/**
 * Title for a note created from shared text: the share subject when there is
 * one, otherwise the first meaningful line, otherwise something derived from
 * the shared link.
 */
fun shareNoteTitle(subject: String?, text: String): String {
    val subjectTitle = sanitizeNoteTitle(subject, fallback = "")
    if (subjectTitle.isNotEmpty()) return subjectTitle

    val firstLine = text.lineSequence()
        .map { it.trim().trimStart('#', '>', '-', '*', ' ').trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()

    if (firstLine.isNotEmpty() && firstUrlIn(firstLine) != firstLine) {
        return sanitizeNoteTitle(firstLine, fallback = "Shared note")
    }

    val url = firstUrlIn(text)
    if (url != null) {
        val withoutScheme = url.substringAfter("://")
        val host = withoutScheme.substringBefore('/').removePrefix("www.")
        val path = withoutScheme.substringAfter('/', missingDelimiterValue = "")
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        val derived = if (path.isEmpty()) host else "$host $path"
        return sanitizeNoteTitle(derived, fallback = "Shared link")
    }

    return "Shared note"
}

/**
 * Content of a note created from shared text. The shared text itself is kept
 * verbatim; the subject becomes a heading when it is not already part of the
 * text, so a shared page keeps its title (and the link stays in the body).
 */
fun shareNoteContent(subject: String?, text: String): String {
    val body = text.trim()
    val cleanSubject = subject?.trim().orEmpty()
    val withHeading = if (
        cleanSubject.isNotEmpty() &&
        !body.contains(cleanSubject, ignoreCase = true)
    ) {
        "# $cleanSubject\n\n$body"
    } else {
        body
    }
    return if (withHeading.endsWith("\n")) withHeading else "$withHeading\n"
}

/**
 * First free path for [baseName].[extension] inside [folder]: the plain name,
 * then "name (2)", "name (3)", ... [exists] decides what is taken, so an
 * existing note is never overwritten.
 */
fun uniqueNotePath(
    folder: String,
    baseName: String,
    extension: String,
    exists: (String) -> Boolean,
): String {
    fun candidate(name: String): String {
        val fileName = if (extension.isEmpty()) name else "$name.$extension"
        return if (folder.isEmpty()) fileName else "$folder/$fileName"
    }

    var path = candidate(baseName)
    var suffix = 2
    while (exists(path)) {
        path = candidate("$baseName ($suffix)")
        suffix += 1
    }
    return path
}

private val DAILY_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd")

fun dailyNoteName(date: LocalDate): String = date.format(DAILY_DATE_FORMAT)

fun dailyNotePath(folder: String, date: LocalDate, extension: String): String {
    val fileName = "${dailyNoteName(date)}.$extension"
    return if (folder.isEmpty()) fileName else "$folder/$fileName"
}

/**
 * Fill a daily-note template. Supported placeholders: `{{date}}`
 * (yyyy-MM-dd) and `{{title}}` (same value, the note name). Unknown
 * placeholders are left untouched.
 */
fun renderDailyTemplate(template: String, date: LocalDate): String {
    val name = dailyNoteName(date)
    return template
        .replace("{{date}}", name)
        .replace("{{title}}", name)
}

/* ---------------------------------------------------------------------- */
/*  pending captures                                                       */
/* ---------------------------------------------------------------------- */

enum class PendingCaptureType { Share, Daily, ShareFiles }

/**
 * One file shared into the app, already copied out of its content URI into
 * the app-private staging area (`filesDir/pending-attachments/<id>/...`):
 * the read grant of a share intent does not survive a reboot, so the bytes
 * must be copied immediately and only the staging path is persisted.
 */
data class PendingAttachment(
    /** Path relative to the staging root, e.g. `<captureId>/photo.jpg`. */
    val stagingPath: String,
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
)

/**
 * A share / daily-note request that could not be turned into a note yet
 * (repository not set up, or a merge conflict is waiting). It is persisted
 * so the shared content is never lost, and replayed once the app can write
 * notes again. [date] is the requested day for daily notes (yyyy-MM-dd),
 * empty for shares. [attachments] is only used by
 * [PendingCaptureType.ShareFiles].
 */
data class PendingCapture(
    val id: String,
    val type: PendingCaptureType,
    val subject: String,
    val text: String,
    val date: String,
    val createdAtMillis: Long,
    val attachments: List<PendingAttachment> = emptyList(),
)

/**
 * Serialize pending captures as one base64 field per column, one capture per
 * line. Base64 keeps arbitrary shared text (newlines, tabs, unicode) intact
 * without pulling a JSON dependency into the pure logic.
 *
 * The 7th field (attachments, itself a base64 blob of tab-separated
 * base64 fields, one attachment per line) was added for shared files:
 * decoding still accepts the legacy 6-field lines so a queue written by an
 * older version is never dropped on upgrade.
 */
fun encodePendingCaptures(captures: List<PendingCapture>): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    fun enc(value: String): String =
        encoder.encodeToString(value.toByteArray(Charsets.UTF_8))

    return captures.joinToString("\n") { capture ->
        val attachments = capture.attachments.joinToString("\n") { attachment ->
            listOf(
                enc(attachment.stagingPath),
                enc(attachment.displayName),
                enc(attachment.mimeType.orEmpty()),
                attachment.sizeBytes.toString(),
            ).joinToString("\t")
        }
        listOf(
            enc(capture.id),
            capture.type.name,
            enc(capture.subject),
            enc(capture.text),
            enc(capture.date),
            capture.createdAtMillis.toString(),
            enc(attachments),
        ).joinToString("\t")
    }
}

fun decodePendingCaptures(encoded: String): List<PendingCapture> {
    if (encoded.isBlank()) return emptyList()
    val decoder = Base64.getUrlDecoder()
    fun dec(value: String): String? = try {
        String(decoder.decode(value), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun decodeAttachments(field: String?): List<PendingAttachment>? {
        if (field == null) return emptyList()
        val blob = dec(field) ?: return null
        if (blob.isEmpty()) return emptyList()
        val attachments = mutableListOf<PendingAttachment>()
        for (line in blob.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size != 4) return null
            attachments.add(
                PendingAttachment(
                    stagingPath = dec(parts[0]) ?: return null,
                    displayName = dec(parts[1]) ?: return null,
                    mimeType = dec(parts[2])?.takeIf { it.isNotEmpty() },
                    sizeBytes = parts[3].toLongOrNull() ?: return null,
                )
            )
        }
        return attachments
    }

    return encoded.lineSequence().mapNotNull { line ->
        val fields = line.split('\t')
        if (fields.size != 6 && fields.size != 7) return@mapNotNull null
        val type = PendingCaptureType.entries.firstOrNull { it.name == fields[1] }
            ?: return@mapNotNull null
        PendingCapture(
            id = dec(fields[0]) ?: return@mapNotNull null,
            type = type,
            subject = dec(fields[2]) ?: return@mapNotNull null,
            text = dec(fields[3]) ?: return@mapNotNull null,
            date = dec(fields[4]) ?: return@mapNotNull null,
            createdAtMillis = fields[5].toLongOrNull() ?: return@mapNotNull null,
            attachments = decodeAttachments(fields.getOrNull(6))
                ?: return@mapNotNull null,
        )
    }.toList()
}
