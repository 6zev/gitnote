package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.WikiResolution
import io.github.wiiznokes.gitnote.manager.findInlineTags
import io.github.wiiznokes.gitnote.manager.firstImagePath
import io.github.wiiznokes.gitnote.manager.frontmatterTags
import io.github.wiiznokes.gitnote.manager.parseTags
import io.github.wiiznokes.gitnote.manager.parseWikiLinks
import io.github.wiiznokes.gitnote.manager.preprocessForGrid
import io.github.wiiznokes.gitnote.manager.preprocessForPreview
import io.github.wiiznokes.gitnote.manager.resolveRelativeDestination
import io.github.wiiznokes.gitnote.manager.resolveWikiTarget
import io.github.wiiznokes.gitnote.manager.tagFromSearchQuery
import io.github.wiiznokes.gitnote.manager.unresolvedWikiNotePath
import io.github.wiiznokes.gitnote.manager.wikiQueryAtCursor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoteLinksTest {

    @Test
    fun wikiQueryAtCursorFindsOpenLink() {
        val text = "hello [[Proj"
        assertEquals(6 to "Proj", wikiQueryAtCursor(text, text.length))
        assertEquals(6 to "", wikiQueryAtCursor("hello [[", 8))
        assertEquals(1 to "img", wikiQueryAtCursor("![[img", 6))
    }

    @Test
    fun wikiQueryAtCursorRejectsClosedOrBrokenLinks() {
        assertNull(wikiQueryAtCursor("[[Done]]", 8))
        assertNull(wikiQueryAtCursor("[[a\nb", 5))
        assertNull(wikiQueryAtCursor("[[a[b", 5))
        assertNull(wikiQueryAtCursor("plain text", 10))
        assertNull(wikiQueryAtCursor("[[a", 1))
    }


    @Test
    fun wikiLinksBasicAliasEmbedAnchor() {
        val links = parseWikiLinks(
            "See [[Project Plan]] and [[notes/Idea|the idea]] " +
                "and [[Guide#Install]] and ![[assets/photo.jpg]]"
        )
        assertEquals(4, links.size)
        assertEquals("Project Plan", links[0].target)
        assertEquals("Project Plan", links[0].display)
        assertEquals("notes/Idea", links[1].target)
        assertEquals("the idea", links[1].display)
        assertEquals("Guide", links[2].target)
        assertTrue(links[3].embed)
        assertEquals("assets/photo.jpg", links[3].target)
    }

    @Test
    fun wikiLinksIgnoredInCode() {
        val content = """
            [[Real]]
            `[[InlineCode]]`
            ```
            [[Fenced]]
            ```
        """.trimIndent()
        assertEquals(listOf("Real"), parseWikiLinks(content).map { it.target })
    }

    @Test
    fun resolveSameFolderWins() {
        val candidates = listOf("a/Plan.md", "b/Plan.md", "Plan.md")
        assertEquals(
            WikiResolution.Resolved("b/Plan.md"),
            resolveWikiTarget("Plan", "b/Other.md", candidates),
        )
        assertEquals(
            WikiResolution.Resolved("Plan.md"),
            resolveWikiTarget("plan", "Other.md", candidates),
        )
    }

    @Test
    fun resolveExplicitPathAndAmbiguous() {
        val candidates = listOf("a/Plan.md", "b/Plan.md")
        assertEquals(
            WikiResolution.Resolved("a/Plan.md"),
            resolveWikiTarget("a/Plan", "c/Other.md", candidates),
        )
        assertEquals(
            WikiResolution.Unresolved,
            resolveWikiTarget("c/Plan", "c/Other.md", candidates),
        )
        val ambiguous = resolveWikiTarget("Plan", "c/Other.md", candidates)
        assertTrue(ambiguous is WikiResolution.Ambiguous)
        assertEquals(candidates, ambiguous.candidates)
        assertEquals(
            WikiResolution.Unresolved,
            resolveWikiTarget("Missing", "c/Other.md", candidates),
        )
    }

    @Test
    fun unresolvedPathNextToSource() {
        assertEquals(
            "notes/New Idea.md",
            unresolvedWikiNotePath("New Idea", "notes/Other.md", "md"),
        )
        assertEquals(
            "projects/Plan.md",
            unresolvedWikiNotePath("projects/Plan", "notes/Other.md", "md"),
        )
        assertEquals(
            "Plan.md",
            unresolvedWikiNotePath("Plan", "Other.md", "md"),
        )
    }

    @Test
    fun tagsInlineNestedAndExclusions() {
        val content = """
            # Heading not a tag
            Working on #project/gitnote and #Done today.
            `#code-tag` and https://example.com/page#fragment
            [link](https://example.com/#anchor)
            ```
            #fenced
            ```
            Issue #123 is not a tag, but #x1 is.
        """.trimIndent()
        assertEquals(
            setOf("project/gitnote", "done", "x1"),
            parseTags(content),
        )
    }

    @Test
    fun tagsFrontmatterForms() {
        assertEquals(
            setOf("work", "project/gitnote"),
            frontmatterTags("---\ntags: [work, project/gitnote]\n---\nbody"),
        )
        assertEquals(
            setOf("a", "b"),
            frontmatterTags("---\ntags:\n  - a\n  - b\ntitle: x\n---\nbody"),
        )
        assertEquals(
            setOf("single"),
            frontmatterTags("---\ntag: single\n---\nbody"),
        )
        // inline + frontmatter merged, frontmatter body not scanned twice
        assertEquals(
            setOf("work", "inline"),
            parseTags("---\ntags: [work]\n---\n#inline here"),
        )
    }

    @Test
    fun tagSearchQuery() {
        assertEquals("work/project", tagFromSearchQuery("#Work/Project"))
        assertEquals(null, tagFromSearchQuery("#work stuff"))
        assertEquals(null, tagFromSearchQuery("work"))
        assertEquals(null, tagFromSearchQuery("#123"))
    }

    @Test
    fun inlineTagOffsets() {
        val content = "a #one b #two/c"
        val found = findInlineTags(content)
        assertEquals(listOf("one", "two/c"), found.map { it.second })
        assertEquals("#one", content.substring(found[0].first))
    }

    @Test
    fun relativeDestinationResolution() {
        assertEquals(
            "assets/photo.jpg",
            resolveRelativeDestination("notes/Plan.md", "../assets/photo.jpg"),
        )
        assertEquals(
            "notes/img/my photo.jpg",
            resolveRelativeDestination("notes/Plan.md", "img/my%20photo.jpg"),
        )
        assertEquals(
            null,
            resolveRelativeDestination("Plan.md", "../outside.jpg"),
        )
        assertEquals(
            null,
            resolveRelativeDestination("Plan.md", "https://example.com/x.jpg"),
        )
        assertEquals(
            null,
            resolveRelativeDestination("Plan.md", "/absolute/x.jpg"),
        )
    }

    @Test
    fun firstImageFromMarkdownAndEmbed() {
        assertEquals(
            "assets/a.jpg",
            firstImagePath(
                "notes/Plan.md",
                "text ![alt](../assets/a.jpg) ![[assets/b.png]]",
            ),
        )
        assertEquals(
            "assets/b.png",
            firstImagePath("Plan.md", "![[assets/b.png]]"),
        )
        assertEquals(
            null,
            firstImagePath("Plan.md", "![remote](https://example.com/a.jpg)"),
        )
    }

    @Test
    fun previewPreprocess() {
        val content = "---\ntags: [work]\n---\n" +
            "See [[Plan|the plan]] #work and [[Missing]] " +
            "![[assets/p.jpg]] [doc](../assets/spec.pdf) `[[code]]`"
        val preview = preprocessForPreview(
            content,
            notePath = "notes/Other.md",
            unresolvedTargets = setOf("Missing"),
        )
        assertTrue(preview.contains("[the plan](gitnote-note://Plan)"), preview)
        assertTrue(preview.contains("[#work](gitnote-tag://work)"), preview)
        assertTrue(preview.contains("Missing (not created)"), preview)
        assertTrue(preview.contains("![p.jpg](assets/p.jpg)"), preview)
        assertTrue(preview.contains("gitnote-file://assets%2Fspec.pdf"), preview)
        assertTrue(preview.contains("`[[code]]`"), preview)
        assertTrue(!preview.contains("tags:"), preview)
    }

    @Test
    fun gridPreprocess() {
        val grid = preprocessForGrid(
            "---\ntags: [work]\n---\nSee [[Plan|the plan]] ![alt](assets/p.jpg) " +
                "[site](https://example.com) #work"
        )
        assertTrue(grid.contains("the plan"), grid)
        assertTrue(!grid.contains("assets/p.jpg"), grid)
        assertTrue(grid.contains("site"), grid)
        assertTrue(grid.contains("#work"), grid)
        assertTrue(!grid.contains("[["), grid)
    }
}
