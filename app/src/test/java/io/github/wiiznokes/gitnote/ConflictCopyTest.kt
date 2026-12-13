package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.conflictCopyPath
import kotlin.test.Test
import kotlin.test.assertEquals

class ConflictCopyTest {

    @Test
    fun copyKeepsFolderAndExtension() {
        assertEquals(
            "folder/note (conflict copy).md",
            conflictCopyPath("folder/note.md") { false }
        )
        assertEquals(
            "note (conflict copy).md",
            conflictCopyPath("note.md") { false }
        )
        assertEquals(
            "archive.tar (conflict copy).gz",
            conflictCopyPath("archive.tar.gz") { false }
        )
        assertEquals(
            "README (conflict copy)",
            conflictCopyPath("README") { false }
        )
    }

    @Test
    fun copyNeverOverwritesExistingFile() {
        val existing = setOf(
            "note (conflict copy).md",
            "note (conflict copy 2).md",
        )
        assertEquals(
            "note (conflict copy 3).md",
            conflictCopyPath("note.md") { it in existing }
        )
    }
}
