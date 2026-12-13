package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.PendingCapture
import io.github.wiiznokes.gitnote.manager.PendingCaptureType
import io.github.wiiznokes.gitnote.manager.dailyNoteName
import io.github.wiiznokes.gitnote.manager.dailyNotePath
import io.github.wiiznokes.gitnote.manager.decodePendingCaptures
import io.github.wiiznokes.gitnote.manager.encodePendingCaptures
import io.github.wiiznokes.gitnote.manager.firstUrlIn
import io.github.wiiznokes.gitnote.manager.renderDailyTemplate
import io.github.wiiznokes.gitnote.manager.sanitizeNoteTitle
import io.github.wiiznokes.gitnote.manager.shareNoteContent
import io.github.wiiznokes.gitnote.manager.shareNoteTitle
import io.github.wiiznokes.gitnote.manager.uniqueNotePath
import io.github.wiiznokes.gitnote.manager.validateRelativeFolder
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickCaptureTest {

    @Test
    fun folderValidationNormalizes() {
        assertEquals("Inbox", validateRelativeFolder("Inbox"))
        assertEquals("Notes/Inbox", validateRelativeFolder(" /Notes//Inbox/ ".replace(" /", "")))
        assertEquals("Notes/Inbox", validateRelativeFolder("Notes\\Inbox"))
        assertEquals("", validateRelativeFolder(""))
        assertEquals("", validateRelativeFolder("   "))
        assertEquals("Nhật ký", validateRelativeFolder("Nhật ký"))
    }

    @Test
    fun folderValidationRejectsTraversalAndAbsolute() {
        assertNull(validateRelativeFolder("../outside"))
        assertNull(validateRelativeFolder("Notes/../../outside"))
        assertNull(validateRelativeFolder("Notes/./Inbox"))
        assertNull(validateRelativeFolder("/etc"))
        assertNull(validateRelativeFolder("C:/notes"))
        assertNull(validateRelativeFolder(".git/hooks"))
        assertNull(validateRelativeFolder("Notes/.GIT"))
        assertNull(validateRelativeFolder("bad:name"))
        assertNull(validateRelativeFolder("bad|name"))
        assertNull(validateRelativeFolder("trailing."))
    }

    @Test
    fun sanitizeTitle() {
        assertEquals("Hello world", sanitizeNoteTitle("Hello: world?", "fallback"))
        assertEquals("a b c", sanitizeNoteTitle("a/b\\c", "fallback"))
        assertEquals("fallback", sanitizeNoteTitle("///", "fallback"))
        assertEquals("fallback", sanitizeNoteTitle(null, "fallback"))
        assertEquals("fallback", sanitizeNoteTitle("   ", "fallback"))
        val long = "x".repeat(200)
        assertEquals(80, sanitizeNoteTitle(long, "fallback").length)
    }

    @Test
    fun shareTitlePrefersSubject() {
        assertEquals(
            "Interesting article",
            shareNoteTitle("Interesting article", "https://example.com/post")
        )
        assertEquals(
            "Interesting article",
            shareNoteTitle("Interesting: article", "body")
        )
    }

    @Test
    fun shareTitleFromFirstLine() {
        assertEquals(
            "Shopping list",
            shareNoteTitle(null, "# Shopping list\n- milk\n- eggs")
        )
        assertEquals(
            "Just a thought",
            shareNoteTitle("", "\n\nJust a thought\nmore")
        )
    }

    @Test
    fun shareTitleFromUrl() {
        assertEquals(
            "example.com blog my-post",
            shareNoteTitle(null, "https://www.example.com/blog/my-post?utm=1")
        )
        assertEquals(
            "example.com",
            shareNoteTitle(null, "https://example.com/")
        )
        assertEquals("Shared note", shareNoteTitle(null, "   "))
    }

    @Test
    fun shareContentKeepsTextAndAddsHeading() {
        assertEquals(
            "# Title\n\nhttps://example.com\n",
            shareNoteContent("Title", "https://example.com")
        )
        // subject already in the body: no duplicated heading
        assertEquals(
            "Title\nhttps://example.com\n",
            shareNoteContent("Title", "Title\nhttps://example.com")
        )
        assertEquals("hello\n", shareNoteContent(null, "hello"))
        assertEquals("hello\n", shareNoteContent("", "hello\n"))
    }

    @Test
    fun firstUrl() {
        assertEquals(
            "https://example.com/a",
            firstUrlIn("see (https://example.com/a).")
        )
        assertNull(firstUrlIn("no link here"))
    }

    @Test
    fun uniquePathNeverOverwrites() {
        assertEquals(
            "Inbox/Note.md",
            uniqueNotePath("Inbox", "Note", "md") { false }
        )
        val existing = setOf("Inbox/Note.md", "Inbox/Note (2).md")
        assertEquals(
            "Inbox/Note (3).md",
            uniqueNotePath("Inbox", "Note", "md") { it in existing }
        )
        assertEquals(
            "Note.md",
            uniqueNotePath("", "Note", "md") { false }
        )
    }

    @Test
    fun dailyNamePathAndTemplate() {
        val date = LocalDate.of(2026, 12, 13)
        assertEquals("2026-12-13", dailyNoteName(date))
        assertEquals("Daily/2026-12-13.md", dailyNotePath("Daily", date, "md"))
        assertEquals("2026-12-13.txt", dailyNotePath("", date, "txt"))
        assertEquals(
            "# 2026-12-13\n\n- [ ] plan\n",
            renderDailyTemplate("# {{date}}\n\n- [ ] plan\n", date)
        )
        assertEquals(
            "2026-12-13 {{unknown}}",
            renderDailyTemplate("{{title}} {{unknown}}", date)
        )
    }

    @Test
    fun pendingCapturesRoundTrip() {
        val captures = listOf(
            PendingCapture(
                id = "1",
                type = PendingCaptureType.Share,
                subject = "Tiêu đề\tcó tab",
                text = "dòng 1\ndòng 2 https://example.com",
                date = "",
                createdAtMillis = 123L,
            ),
            PendingCapture(
                id = "2",
                type = PendingCaptureType.Daily,
                subject = "",
                text = "",
                date = "2026-12-13",
                createdAtMillis = 456L,
            ),
        )
        assertEquals(captures, decodePendingCaptures(encodePendingCaptures(captures)))
        assertEquals(emptyList(), decodePendingCaptures(""))
        assertEquals(emptyList(), decodePendingCaptures("not a valid line"))
    }
}
