package io.github.wiiznokes.gitnote.manager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.util.UUID

private const val TAG = "AttachmentImporter"

/**
 * Copies attachment bytes out of content URIs (share sheet, file picker,
 * clipboard) into app-private files. A share intent's read grant is
 * temporary, so this must happen immediately when the intent arrives;
 * only the copied file is ever persisted or queued.
 */
object AttachmentImporter {

    /** Staging area for shared files waiting for a usable repository. */
    fun stagingRoot(context: Context): File =
        File(context.filesDir, "pending-attachments")

    data class ImportedFile(
        val source: AttachmentSource,
        /** Path relative to [stagingRoot], for the pending queue. */
        val stagingPath: String,
    )

    /**
     * Copy every [uris] into `pending-attachments/<captureId>/`. Files
     * above [MAX_ATTACHMENT_BYTES] and unreadable URIs are skipped and
     * reported in the second return value (display names), never silently.
     */
    fun stageSharedFiles(
        context: Context,
        captureId: String,
        uris: List<Uri>,
    ): Pair<List<PendingAttachment>, List<String>> {
        val staged = mutableListOf<PendingAttachment>()
        val skipped = mutableListOf<String>()
        for (uri in uris) {
            val imported = copyUri(
                context = context,
                uri = uri,
                targetDir = File(stagingRoot(context), captureId),
            )
            if (imported == null) {
                skipped.add(displayName(context, uri) ?: "file")
            } else {
                staged.add(
                    PendingAttachment(
                        stagingPath = "$captureId/${imported.source.file.name}",
                        displayName = imported.source.displayName,
                        mimeType = imported.source.mimeType,
                        sizeBytes = imported.source.sizeBytes,
                    )
                )
            }
        }
        return staged to skipped
    }

    /**
     * Copy picker/clipboard [uris] into a temp folder for immediate
     * attaching in the editor. Returns the sources plus skipped names.
     */
    fun importForEditor(
        context: Context,
        uris: List<Uri>,
    ): Pair<List<AttachmentSource>, List<String>> {
        val dir = File(context.cacheDir, "attach-${UUID.randomUUID()}")
        val sources = mutableListOf<AttachmentSource>()
        val skipped = mutableListOf<String>()
        for (uri in uris) {
            val imported = copyUri(context, uri, dir)
            if (imported == null) {
                skipped.add(displayName(context, uri) ?: "file")
            } else {
                sources.add(imported.source)
            }
        }
        return sources to skipped
    }

    /** Image URI currently on the clipboard, if any (paste support). */
    fun clipboardImageUri(context: Context): Uri? {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
            ?: return null
        val clip: ClipData = clipboard.primaryClip ?: return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val type = context.contentResolver.getType(uri)
            if (type?.startsWith("image/") == true) return uri
        }
        return null
    }

    fun displayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "can't query display name: ${e.message}")
            null
        }
    }

    private fun copyUri(context: Context, uri: Uri, targetDir: File): ImportedFile? {
        val resolver = context.contentResolver
        val mimeType = try {
            resolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        val name = displayName(context, uri)
            ?: "attachment.${extensionForMimeType(mimeType).ifEmpty { "bin" }}"
        val safeName = sanitizeAttachmentName(name, mimeType)

        return try {
            targetDir.mkdirs()
            // unique staging name: two shared files may share a display name
            var target = File(targetDir, safeName)
            var suffix = 2
            while (target.exists()) {
                val base = safeName.substringBeforeLast('.', missingDelimiterValue = safeName)
                val extension = safeName.substringAfterLast('.', missingDelimiterValue = "")
                target = File(
                    targetDir,
                    if (extension.isEmpty()) "$base ($suffix)" else "$base ($suffix).$extension",
                )
                suffix++
            }
            val temp = File(targetDir, ".copy-${System.nanoTime()}.tmp")
            var total = 0L
            val input = resolver.openInputStream(uri) ?: return null
            input.use { stream ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_ATTACHMENT_BYTES) {
                            temp.delete()
                            Log.w(TAG, "attachment too large, skipped: $name")
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (total == 0L) {
                temp.delete()
                return null
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = false)
                temp.delete()
            }
            ImportedFile(
                source = AttachmentSource(
                    file = target,
                    displayName = name,
                    mimeType = mimeType,
                    sizeBytes = total,
                ),
                stagingPath = target.name,
            )
        } catch (e: Exception) {
            Log.w(TAG, "can't copy attachment $name: ${e.message}")
            null
        }
    }
}
