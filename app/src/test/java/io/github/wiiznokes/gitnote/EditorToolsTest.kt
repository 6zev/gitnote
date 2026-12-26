package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.findMatches
import io.github.wiiznokes.gitnote.manager.markdownPreviewFindOrdinal
import io.github.wiiznokes.gitnote.manager.fractionOffset
import io.github.wiiznokes.gitnote.manager.offsetFraction
import io.github.wiiznokes.gitnote.manager.parseOutline
import io.github.wiiznokes.gitnote.manager.replaceAllMatches
import io.github.wiiznokes.gitnote.manager.textStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorToolsTest {

    @Test
    fun `markdown outline skips frontmatter and fenced code`() {
        val content = """
            ---
            title: x
            ---
            # One
            text
            ## Two ##
            ```
            # not a heading
            ```
            ### Three
            #notheading
        """.trimIndent()
        val outline = parseOutline(content, "md")
        assertEquals(listOf("One", "Two", "Three"), outline.map { it.title })
        assertEquals(listOf(1, 2, 3), outline.map { it.level })
        assertEquals(content.indexOf("# One"), outline[0].offset)
    }

    @Test
    fun `code outline lists declarations with indent levels`() {
        val content = """
            class Foo:
                def bar(self):
                    pass
            def top():
                pass
        """.trimIndent()
        val outline = parseOutline(content, "py")
        assertEquals(listOf("class Foo", "def bar", "def top"), outline.map { it.title })
        assertEquals(listOf(1, 2, 1), outline.map { it.level })
    }

    @Test
    fun `outline is empty for plain text`() {
        assertTrue(parseOutline("# hi\nclass Foo", "txt").isEmpty())
    }

    @Test
    fun `find matches case sensitivity and overlap`() {
        assertEquals(3, findMatches("Aa aa AA", "aa").size)
        assertEquals(1, findMatches("Aa aa AA", "aa", caseSensitive = true).size)
        assertEquals(listOf(0..1), findMatches("aaa", "aa"))
        assertTrue(findMatches("abc", "").isEmpty())
    }

    @Test
    fun `replace all counts and preserves the rest`() {
        val (text, count) = replaceAllMatches("foo bar Foo", "foo", "baz")
        assertEquals("baz bar baz", text)
        assertEquals(2, count)
        assertEquals("abc" to 0, replaceAllMatches("abc", "x", "y"))
    }

    @Test
    fun `preview find ordinal skips non-rendered matches`() {
        val content = """
            ---
            title: git
            ---
            git one
            ```
            git in fence
            ```
            `git` span and [x](https://git.example) link
            git two
        """.trimIndent()
        val matches = findMatches(content, "git")
        // frontmatter, one, fence, span, link destination, two
        assertEquals(6, matches.size)
        assertEquals(-1, markdownPreviewFindOrdinal(content, matches, 0))
        assertEquals(0, markdownPreviewFindOrdinal(content, matches, 1))
        assertEquals(-1, markdownPreviewFindOrdinal(content, matches, 2))
        assertEquals(-1, markdownPreviewFindOrdinal(content, matches, 3))
        assertEquals(-1, markdownPreviewFindOrdinal(content, matches, 4))
        // the last painted occurrence is ordinal 1, not source index 5
        assertEquals(1, markdownPreviewFindOrdinal(content, matches, 5))
        assertEquals(-1, markdownPreviewFindOrdinal(content, matches, -1))
    }

    @Test
    fun `text stats`() {
        assertEquals(0, textStats("").words)
        val stats = textStats("one two\nthree  four\n")
        assertEquals(4, stats.words)
        assertEquals(3, stats.lines)
        assertEquals(1, stats.readingMinutes)
    }

    @Test
    fun `fractions round trip and clamp`() {
        assertEquals(0.5f, offsetFraction(50, 100))
        assertEquals(50, fractionOffset(0.5f, 100))
        assertEquals(0, fractionOffset(-1f, 100))
        assertEquals(100, fractionOffset(2f, 100))
        assertEquals(0f, offsetFraction(10, 0))
    }
}
