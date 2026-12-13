package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.AttachmentSource
import io.github.wiiznokes.gitnote.manager.PendingAttachment
import io.github.wiiznokes.gitnote.manager.PendingCapture
import io.github.wiiznokes.gitnote.manager.PendingCaptureType
import io.github.wiiznokes.gitnote.manager.StoredAttachment
import io.github.wiiznokes.gitnote.manager.attachmentMarkdown
import io.github.wiiznokes.gitnote.manager.decodePendingCaptures
import io.github.wiiznokes.gitnote.manager.encodePendingCaptures
import io.github.wiiznokes.gitnote.manager.relativeDestination
import io.github.wiiznokes.gitnote.manager.sanitizeAttachmentName
import io.github.wiiznokes.gitnote.manager.storeAttachment
import io.github.wiiznokes.gitnote.manager.validateRelativeFolder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttachmentsTest {

    @Test
    fun sanitizeNames() {
        assertEquals("photo.jpg", sanitizeAttachmentName("../../photo.jpg", "image/jpeg"))
        assertEquals("my file.png", sanitizeAttachmentName("my:file?.png", null))
        assertEquals("attachment.jpg", sanitizeAttachmentName("", "image/jpeg"))
        assertEquals("scan.pdf", sanitizeAttachmentName("scan", "application/pdf"))
        assertEquals("archive.zip", sanitizeAttachmentName("archive.ZIP", null))
    }

    @Test
    fun relativeDestinationsByDepth() {
        assertEquals(
            "assets/photo.jpg",
            relativeDestination("", "assets/photo.jpg"),
        )
        assertEquals(
            "../assets/photo.jpg",
            relativeDestination("notes", "assets/photo.jpg"),
        )
        assertEquals(
            "../../assets/photo.jpg",
            relativeDestination("a/b", "assets/photo.jpg"),
        )
        assertEquals(
            "photo.jpg",
            relativeDestination("assets", "assets/photo.jpg"),
        )
        assertEquals(
            "../other/photo.jpg",
            relativeDestination("notes", "other/photo.jpg"),
        )
    }

    @Test
    fun markdownSnippets() {
        val image = StoredAttachment("assets/my photo.jpg", isImage = true, deduplicated = false)
        assertEquals(
            "![my photo.jpg](<../assets/my photo.jpg>)",
            attachmentMarkdown("notes", image),
        )
        val doc = StoredAttachment("assets/spec.pdf", isImage = false, deduplicated = false)
        assertEquals(
            "[spec.pdf](../assets/spec.pdf)",
            attachmentMarkdown("notes", doc),
        )
    }

    @Test
    fun assetsFolderValidation() {
        assertEquals("assets", validateRelativeFolder("assets"))
        assertEquals("media/files", validateRelativeFolder("media/files"))
        assertEquals(null, validateRelativeFolder("../outside"))
        assertEquals(null, validateRelativeFolder(".git/assets"))
        assertEquals(null, validateRelativeFolder("/absolute"))
    }

    @Test
    fun storeDedupAndNameCollision() {
        val repo = Files.createTempDirectory("gitnote-attach").toFile()
        try {
            val first = File(repo, "source1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val sameContent = File(repo, "source2.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val otherContent = File(repo, "source3.jpg").apply { writeBytes(byteArrayOf(9, 9, 9)) }

            val stored1 = storeAttachment(
                repo.absolutePath, "assets",
                AttachmentSource(first, "photo.jpg", "image/jpeg", 3),
            )
            assertEquals("assets/photo.jpg", stored1.relativePath)
            assertFalse(stored1.deduplicated)

            // identical bytes under another name: reused, not duplicated
            val stored2 = storeAttachment(
                repo.absolutePath, "assets",
                AttachmentSource(sameContent, "copy.jpg", "image/jpeg", 3),
            )
            assertEquals("assets/photo.jpg", stored2.relativePath)
            assertTrue(stored2.deduplicated)

            // same name, different bytes: suffix, case-insensitive
            val stored3 = storeAttachment(
                repo.absolutePath, "assets",
                AttachmentSource(otherContent, "PHOTO.jpg", "image/jpeg", 3),
            )
            assertEquals("assets/PHOTO (2).jpg", stored3.relativePath)
            assertFalse(stored3.deduplicated)
            assertEquals(
                2,
                File(repo, "assets").listFiles()?.count { it.isFile },
            )
        } finally {
            repo.deleteRecursively()
        }
    }

    @Test
    fun pendingCaptureWithAttachmentsRoundTrip() {
        val captures = listOf(
            PendingCapture(
                id = "id-1",
                type = PendingCaptureType.ShareFiles,
                subject = "Photos",
                text = "look",
                date = "",
                createdAtMillis = 42,
                attachments = listOf(
                    PendingAttachment("id-1/photo.jpg", "photo.jpg", "image/jpeg", 123),
                    PendingAttachment("id-1/spec.pdf", "spec.pdf", "application/pdf", 456),
                ),
            ),
            PendingCapture(
                id = "id-2",
                type = PendingCaptureType.Share,
                subject = "",
                text = "hello",
                date = "",
                createdAtMillis = 43,
            ),
        )
        assertEquals(captures, decodePendingCaptures(encodePendingCaptures(captures)))
    }

    @Test
    fun pendingCaptureLegacyFormatStillDecodes() {
        // 6-field line written by the previous version (base64url, no padding)
        val encoder = java.util.Base64.getUrlEncoder().withoutPadding()
        fun enc(value: String) =
            encoder.encodeToString(value.toByteArray(Charsets.UTF_8))
        val legacy = listOf(
            enc("old-id"), "Share", enc("subject"), enc("text"), enc(""), "99",
        ).joinToString("\t")
        val decoded = decodePendingCaptures(legacy)
        assertEquals(1, decoded.size)
        assertEquals("old-id", decoded[0].id)
        assertEquals("text", decoded[0].text)
        assertTrue(decoded[0].attachments.isEmpty())
    }
}
