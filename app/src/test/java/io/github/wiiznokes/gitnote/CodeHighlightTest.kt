package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.CodeTokenType
import io.github.wiiznokes.gitnote.manager.MAX_HIGHLIGHT_CHARS
import io.github.wiiznokes.gitnote.manager.hasCodeHighlight
import io.github.wiiznokes.gitnote.manager.highlightCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeHighlightTest {

    private fun typesByText(text: String, extension: String): Map<String, CodeTokenType> =
        highlightCode(text, extension).associate { span ->
            text.substring(span.start, span.end) to span.type
        }

    @Test
    fun pythonTokensMatchMtStyle() {
        val text = """
            def push(data, timeout=60):
                # đẩy file lên
                print(f"url {data}")
                if data is None:
                    return 42
                return len(data)
        """.trimIndent()
        val tokens = typesByText(text, "py")
        assertEquals(CodeTokenType.KEYWORD, tokens["def"])
        assertEquals(CodeTokenType.FUNCTION, tokens["push"])
        assertEquals(CodeTokenType.NUMBER, tokens["60"])
        assertEquals(CodeTokenType.COMMENT, tokens["# đẩy file lên"])
        assertEquals(CodeTokenType.BUILTIN, tokens["print"])
        assertEquals(CodeTokenType.STRING, tokens["f\"url {data}\""])
        assertEquals(CodeTokenType.KEYWORD, tokens["if"])
        assertEquals(CodeTokenType.CONSTANT, tokens["None"])
        assertEquals(CodeTokenType.NUMBER, tokens["42"])
        assertEquals(CodeTokenType.BUILTIN, tokens["len"])
    }

    @Test
    fun pythonTripleStringAndDecorator() {
        val text = "@app.route(\"/x\")\ndef f():\n    \"\"\"doc\nstring\"\"\"\n    pass"
        val tokens = typesByText(text, "py")
        assertEquals(CodeTokenType.ANNOTATION, tokens["@app"])
        assertEquals(CodeTokenType.STRING, tokens["\"/x\""])
        assertEquals(CodeTokenType.STRING, tokens["\"\"\"doc\nstring\"\"\""])
        assertEquals(CodeTokenType.KEYWORD, tokens["pass"])
    }

    @Test
    fun stringContentIsNotTokenized() {
        val text = "x = \"def return 123 # not code\""
        val spans = highlightCode(text, "py")
        assertEquals(1, spans.size)
        assertEquals(CodeTokenType.STRING, spans[0].type)
    }

    @Test
    fun javascriptCommentsAndTemplate() {
        val text = "// note\nconst s = `hi ${'$'}{name}`;\n/* block */\nreturn true;"
        val tokens = typesByText(text, "js")
        assertEquals(CodeTokenType.COMMENT, tokens["// note"])
        assertEquals(CodeTokenType.KEYWORD, tokens["const"])
        assertEquals(CodeTokenType.STRING, tokens["`hi ${'$'}{name}`"])
        assertEquals(CodeTokenType.COMMENT, tokens["/* block */"])
        assertEquals(CodeTokenType.CONSTANT, tokens["true"])
    }

    @Test
    fun jsonKeysAndValues() {
        val text = """{"name": "gitnote", "count": 3, "ok": true}"""
        val tokens = typesByText(text, "json")
        assertEquals(CodeTokenType.KEY, tokens["\"name\""])
        assertEquals(CodeTokenType.STRING, tokens["\"gitnote\""])
        assertEquals(CodeTokenType.NUMBER, tokens["3"])
        assertEquals(CodeTokenType.CONSTANT, tokens["true"])
    }

    @Test
    fun yamlKeys() {
        val text = "name: gitnote\ncount: 3\n# comment\nenabled: true"
        val tokens = typesByText(text, "yaml")
        assertEquals(CodeTokenType.KEY, tokens["name"])
        assertEquals(CodeTokenType.KEY, tokens["count"])
        assertEquals(CodeTokenType.COMMENT, tokens["# comment"])
        assertEquals(CodeTokenType.CONSTANT, tokens["true"])
    }

    @Test
    fun htmlTagsAndAttributes() {
        val text = """<a href="https://example.com">link</a><!-- note -->"""
        val tokens = typesByText(text, "html")
        assertEquals(CodeTokenType.KEYWORD, tokens["<a"])
        assertEquals(CodeTokenType.FUNCTION, tokens["href"])
        assertEquals(CodeTokenType.STRING, tokens["\"https://example.com\""])
        assertEquals(CodeTokenType.COMMENT, tokens["<!-- note -->"])
    }

    @Test
    fun rustLifetimeIsNotAString() {
        val text = "fn f<'a>(x: &'a str) -> char { 'x' }"
        val spans = highlightCode(text, "rs")
        val strings = spans.filter { it.type == CodeTokenType.STRING }
            .map { text.substring(it.start, it.end) }
        assertEquals(listOf("'x'"), strings)
    }

    @Test
    fun diffLines() {
        val text = "@@ -1 +1 @@\n-old\n+new\n context"
        val types = highlightCode(text, "diff").map { it.type }
        assertEquals(
            listOf(CodeTokenType.ANNOTATION, CodeTokenType.REMOVED, CodeTokenType.ADDED),
            types,
        )
    }

    @Test
    fun plainTextAndOversizedFilesAreLeftAlone() {
        assertFalse(hasCodeHighlight("txt"))
        assertFalse(hasCodeHighlight("md"))
        assertTrue(hasCodeHighlight("py"))
        assertTrue(highlightCode("def f(): pass", "txt").isEmpty())
        val big = "x = 1\n".repeat(MAX_HIGHLIGHT_CHARS / 6 + 1)
        assertTrue(highlightCode(big, "py").isEmpty())
    }

    @Test
    fun spansAreOrderedAndNonOverlapping() {
        val text = "def f(x=1):\n    return f\"{x}\" # done\n"
        val spans = highlightCode(text, "py")
        var previousEnd = 0
        for (span in spans) {
            assertTrue(span.start >= previousEnd)
            assertTrue(span.end > span.start)
            previousEnd = span.end
        }
    }
}
