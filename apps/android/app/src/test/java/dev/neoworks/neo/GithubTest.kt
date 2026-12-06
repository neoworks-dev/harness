package dev.neoworks.neo

import dev.neoworks.neo.github.CloseReason
import dev.neoworks.neo.github.Detail
import dev.neoworks.neo.github.FieldChange
import dev.neoworks.neo.github.GithubJson
import dev.neoworks.neo.github.IssueSettings
import dev.neoworks.neo.github.Kind
import dev.neoworks.neo.github.LineTarget
import dev.neoworks.neo.github.OrgField
import dev.neoworks.neo.github.ReviewComment
import dev.neoworks.neo.github.Summary
import dev.neoworks.neo.github.closeArgs
import dev.neoworks.neo.github.editArgs
import dev.neoworks.neo.github.editBodyArgs
import dev.neoworks.neo.github.editCommentArgs
import dev.neoworks.neo.github.fieldChanges
import dev.neoworks.neo.github.githubError
import dev.neoworks.neo.github.listArgs
import dev.neoworks.neo.github.parseInline
import dev.neoworks.neo.github.parseMarkdown
import dev.neoworks.neo.github.placeComments
import dev.neoworks.neo.github.reviewCommentArgs
import dev.neoworks.neo.github.selectRange
import dev.neoworks.neo.github.setFieldArgs
import dev.neoworks.neo.github.splitDiff
import dev.neoworks.neo.github.targetOf
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.ui.render.expandToFile
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.ParagraphBlock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubTest {
    private val diff = """
        diff --git a/src/a.kt b/src/a.kt
        index 111..222 100644
        --- a/src/a.kt
        +++ b/src/a.kt
        @@ -10,4 +10,5 @@ fun main() {
         keep
        -old one
        -old two
        +new one
        +new two
        +new three
         tail
        @@ -40,2 +41,2 @@
         other
        -gone
        +here
        diff --git a/img.png b/img.png
        new file mode 100644
        Binary files /dev/null and b/img.png differ
        diff --git a/old.txt b/new.txt
        similarity index 90%
        rename from old.txt
        rename to new.txt
        --- a/old.txt
        +++ b/new.txt
        @@ -1 +1 @@
        -a
        +b
        \ No newline at end of file
    """.trimIndent() + "\n"

    // ---- Frames --------------------------------------------------------------------------------

    @Test
    fun theCallFrameCarriesCwdCommandAndArgs() {
        val frame = Outgoing.githubCall("a7", "/home/me/site", "issue", buildJsonObject { put("repo", "acme/site"); put("number", 12) })
        assertEquals("github.call", frame["topic"]!!.jsonPrimitive.content)
        assertEquals("a7", frame["id"]!!.jsonPrimitive.content)
        val payload = frame["payload"]!!.jsonObject
        assertEquals("/home/me/site", payload["cwd"]!!.jsonPrimitive.content)
        assertEquals("issue", payload["command"]!!.jsonPrimitive.content)
        assertEquals(12, payload["args"]!!.jsonObject["number"]!!.jsonPrimitive.int)
    }

    @Test
    fun aResultIsRoutedByItsIdAndKeepsItsValue() {
        val result = Incoming.parse("""{"topic":"github.result","id":"a7","payload":{"value":["acme/site"]}}""")
        assertTrue(result is Incoming.GithubResult)
        assertEquals("a7", result?.replyTo)
        assertEquals(JsonArray(listOf(JsonPrimitive("acme/site"))), (result as Incoming.GithubResult).value)
        // A write answers null: still a result.
        val nothing = Incoming.parse("""{"topic":"github.result","id":"a8","payload":{"value":null}}""") as Incoming.GithubResult
        assertEquals(JsonNull, nothing.value)
    }

    @Test
    fun aFailureKeepsItsKind() {
        assertEquals("NotAuth", githubError("NotAuth: run gh auth login").kind)
        assertEquals("run gh auth login", githubError("NotAuth: run gh auth login").detail)
        assertEquals("NotRepo", githubError("NotRepo: not a github repo").kind)
        assertEquals("GhMissing", githubError("GhMissing: gh not found").kind)
        // Anything the daemon says that isn't one of the kinds is gh failing.
        assertEquals("GhFailed", githubError("unknown topic").kind)
        assertEquals("GhFailed", githubError("GhFailed: HTTP 404: Not Found").kind)
    }

    @Test
    fun answersDecodeWithMissingAndExtraFields() {
        val detail = GithubJson.decodeFromString(
            Detail.serializer(),
            """{"kind":"pr","number":4,"title":"t","state":"draft","milestone":null,"somethingNew":1,"headSha":"abc",
               "reviewComments":[{"path":"a.kt","line":null,"old":true,"body":"b"}]}""",
        )
        assertTrue(detail.isPr)
        assertEquals("", detail.milestone)
        assertEquals("abc", detail.headSha)
        assertNull(detail.reviewComments[0].line)
        assertTrue(detail.reviewComments[0].old)
        val rows = GithubJson.decodeFromString(ListSerializer(Summary.serializer()), """[{"number":1,"title":"x","updatedMs":5}]""")
        assertEquals("open", rows[0].state)
    }

    // ---- Args --------------------------------------------------------------------------------

    @Test
    fun listArgsLeaveOutWhatIsDefault() {
        val open = listArgs("acme/site", all = false, query = "  ")
        assertEquals(setOf("repo"), open.keys)
        val all = listArgs("acme/site", all = true, query = " crash ")
        assertTrue(all["all"]!!.jsonPrimitive.boolean)
        assertEquals("crash", all["query"]!!.jsonPrimitive.content)
    }

    @Test
    fun editSendsOnlyWhatChanged() {
        val before = IssueSettings("Title", setOf("bug", "ui"), setOf("ann"), "v1", "Bug")
        assertNull(editArgs("a/b", Kind.Issue, 3, before, before))

        val after = before.copy(
            title = "New title",
            labels = setOf("bug", "docs"),
            assignees = setOf("bob"),
            milestone = "",
            issueType = "Task",
        )
        val args = editArgs("a/b", Kind.Issue, 3, before, after)!!
        assertEquals("a/b", args["repo"]!!.jsonPrimitive.content)
        assertEquals("issue", args["kind"]!!.jsonPrimitive.content)
        assertEquals(3, args["number"]!!.jsonPrimitive.int)
        assertEquals("New title", args["title"]!!.jsonPrimitive.content)
        assertEquals(listOf("docs"), args["addLabels"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("ui"), args["removeLabels"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("bob"), args["addAssignees"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("ann"), args["removeAssignees"]!!.jsonArray.map { it.jsonPrimitive.content })
        // Cleared is null; a name sets it.
        assertEquals(JsonNull, args["milestone"])
        assertEquals("Task", args["issueType"]!!.jsonPrimitive.content)
    }

    @Test
    fun aTitleLeftBlankIsNotSent() {
        val before = IssueSettings(title = "Title")
        assertNull(editArgs("a/b", Kind.Pr, 3, before, before.copy(title = "   ")))
    }

    @Test
    fun fieldsChangeOnlyWhereTheValueDiffers() {
        val priority = OrgField(7, "Priority", "single_select", listOf("High", "Low"))
        val points = OrgField(8, "Points", "number")
        val notes = OrgField(9, "Notes", "text")
        val changes = fieldChanges(
            listOf(priority, points, notes),
            before = mapOf("Priority" to "Low", "Points" to "3"),
            after = mapOf("Priority" to "High", "Points" to "3", "Notes" to "  "),
        )
        assertEquals(listOf(FieldChange(priority, "High")), changes)
        val args = setFieldArgs("a/b", 3, "a", changes[0])
        assertEquals(7, args["field"]!!.jsonPrimitive.int)
        assertEquals("High", args["value"]!!.jsonPrimitive.content)
        assertEquals("a", args["owner"]!!.jsonPrimitive.content)
    }

    @Test
    fun closeTakesAReasonOnlyForAnIssue() {
        assertEquals("not planned", closeArgs("a/b", Kind.Issue, 3, CloseReason.NotPlanned)["reason"]!!.jsonPrimitive.content)
        assertNull(closeArgs("a/b", Kind.Pr, 3, CloseReason.Completed)["reason"])
    }

    @Test
    fun editingTheDescriptionNamesTheItemAndEditingACommentNamesTheComment() {
        val body = editBodyArgs("a/b", Kind.Pr, 31, "new text")
        assertEquals(setOf("repo", "kind", "number", "body"), body.keys)
        assertEquals("pr", body["kind"]!!.jsonPrimitive.content)
        assertEquals(31, body["number"]!!.jsonPrimitive.int)
        val comment = editCommentArgs("a/b", 9001, "better")
        assertEquals(setOf("repo", "id", "body"), comment.keys)
        assertEquals(9001, comment["id"]!!.jsonPrimitive.int)
        assertEquals("better", comment["body"]!!.jsonPrimitive.content)
    }

    @Test
    fun aLineCommentNamesTheCommitAndTheSide() {
        val args = reviewCommentArgs("a/b", 5, "deadbeef", LineTarget("src/a.kt", 10, 12, old = false), "why?")
        assertEquals("deadbeef", args["sha"]!!.jsonPrimitive.content)
        assertEquals(10, args["start"]!!.jsonPrimitive.int)
        assertEquals(12, args["end"]!!.jsonPrimitive.int)
        assertNull(args["old"])
        val removed = reviewCommentArgs("a/b", 5, "deadbeef", LineTarget("src/a.kt", 11, 11, old = true), "gone?")
        assertTrue(removed["old"]!!.jsonPrimitive.boolean)
    }

    // ---- The diff -----------------------------------------------------------------------------

    @Test
    fun aDiffSplitsIntoNumberedFiles() {
        val files = splitDiff(diff)
        assertEquals(listOf("src/a.kt", "img.png", "new.txt"), files.map { it.path })
        val a = files[0]
        assertEquals(2, a.lines.count { it.kind == "hunk" })
        assertEquals(4, a.added)
        assertEquals(3, a.removed)
        // Context counts both sides, removed lines the old side, added lines the new.
        val keep = a.lines[1]
        assertEquals(10 to 10, keep.old to keep.new)
        val gone = a.lines[2]
        assertEquals("remove", gone.kind)
        assertEquals(11 to null, gone.old to gone.new)
        val firstNew = a.lines[4]
        assertEquals("add", firstNew.kind)
        assertEquals(null to 11, firstNew.old to firstNew.new)
        val tail = a.lines[7]
        assertEquals(13 to 14, tail.old to tail.new)
        // The second hunk restarts the numbers.
        assertEquals(41, a.lines[9].new)
    }

    @Test
    fun aBinaryFileHasNoLinesAndARenameKeepsItsOldName() {
        val files = splitDiff(diff)
        assertTrue(files[1].lines.isEmpty())
        assertEquals("old.txt", files[2].oldPath)
        assertTrue(files[2].renamed)
        // "\ No newline" is not a line.
        assertEquals(listOf("hunk", "remove", "add"), files[2].lines.map { it.kind })
    }

    @Test
    fun aRemovedLineStartingWithDashesIsStillRemoved() {
        val files = splitDiff("diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -1,2 +1,1 @@\n--- a comment\n keep\n")
        assertEquals(listOf("hunk", "remove", "context"), files[0].lines.map { it.kind })
    }

    // ---- The whole file -----------------------------------------------------------------------

    /** The new version of src/a.kt of [diff]: 45 lines, the hunks at 10-14 and 41-42. */
    private val newFile = (1..45).map { "line $it" }

    @Test
    fun hunksSpreadOverTheWholeNewFile() {
        val a = splitDiff(diff)[0]
        val whole = expandToFile(a.lines, newFile)
        // Every line of the new file once, plus the three removed lines: no hunk headers.
        assertEquals(45 + 3, whole.size)
        assertTrue(whole.none { it.kind == "hunk" })
        assertEquals((1..45).toList(), whole.filter { it.kind != "remove" }.map { it.new })
        // The lines before the first hunk are context, numbered alike on both sides.
        assertEquals(5 to 5, whole[4].old to whole[4].new)
        // The hunk's lines are where they were: the removed ones right after line 10, then the added.
        val at = whole.indexOfFirst { it.kind == "remove" }
        assertEquals(10, whole[at - 1].new)
        assertEquals(listOf("remove", "remove", "add", "add", "add", "context"), whole.drop(at).take(6).map { it.kind })
        // Between the hunks the old numbers fall one behind the new: 13 old is 14 new after the first hunk.
        val between = whole.first { it.new == 20 }
        assertEquals("context", between.kind)
        assertEquals(19, between.old)
        // And after the second hunk's last line the rest follows, with the second hunk's offset (-1 still).
        val last = whole.last()
        assertEquals(45, last.new)
        assertEquals(44, last.old)
    }

    @Test
    fun aHunkWithoutContextAndAFileWithoutHunks() {
        val onlyAdd = listOf(DiffLine("add", "new", null, 2))
        val out = expandToFile(onlyAdd, listOf("a", "new", "c"))
        assertEquals(listOf("context", "add", "context"), out.map { it.kind })
        // After an added line the old side is one behind.
        assertEquals(2 to 3, out[2].old to out[2].new)
        // A removed line first of all: it sits before the new line in its place.
        val onlyRemove = listOf(DiffLine("remove", "b", 2, null))
        val gone = expandToFile(onlyRemove, listOf("a", "c"))
        assertEquals(listOf("context", "remove", "context"), gone.map { it.kind })
        assertEquals(3 to 2, gone[2].old to gone[2].new)
        // No hunks: the file as context.
        assertEquals(listOf("context", "context"), expandToFile(emptyList(), listOf("x", "y")).map { it.kind })
    }

    @Test
    fun aDeletedFileIsOnlyRemovedLines() {
        val files = splitDiff("diff --git a/x b/x\ndeleted file mode 100644\n--- a/x\n+++ /dev/null\n@@ -1,2 +0,0 @@\n-a\n-b\n")
        assertTrue(files[0].deleted)
        assertFalse(splitDiff(diff)[0].deleted)
    }

    @Test
    fun aLineOfTheExpandedFileCanBeCommentedOn() {
        val a = splitDiff(diff)[0]
        val whole = a.copy(lines = expandToFile(a.lines, newFile))
        val index = whole.lines.indexOfFirst { it.kind == "context" && it.new == 20 }
        assertEquals(LineTarget("src/a.kt", 20, 20, old = false), targetOf(whole, index..index))
        // A comment on line 20 goes under it, though it was outside the hunks.
        val placed = placeComments(whole, listOf(ReviewComment(path = "src/a.kt", line = 20, body = "here")))
        assertEquals(listOf("here"), placed.byLine[index]!!.map { it.body })
    }

    // ---- Tapping lines ------------------------------------------------------------------------

    @Test
    fun aTappedAddedLineIsCommentedOnByItsNewNumber() {
        val a = splitDiff(diff)[0]
        assertEquals(LineTarget("src/a.kt", 12, 12, old = false), targetOf(a, 5..5))
    }

    @Test
    fun aRemovedLineAloneIsCommentedOnByItsOldNumber() {
        val a = splitDiff(diff)[0]
        assertEquals(LineTarget("src/a.kt", 11, 11, old = true), targetOf(a, 2..2))
        assertEquals(LineTarget("src/a.kt", 11, 12, old = true), targetOf(a, 2..3))
    }

    @Test
    fun aRangeAcrossRemovedAndAddedLinesIsOfTheNewVersion() {
        val a = splitDiff(diff)[0]
        // keep, two removed, two added: the new side is 10, 11, 12.
        assertEquals(LineTarget("src/a.kt", 10, 12, old = false), targetOf(a, 1..5))
    }

    @Test
    fun aHunkHeaderIsNothingToCommentOn() {
        val a = splitDiff(diff)[0]
        assertNull(targetOf(a, 0..0))
    }

    @Test
    fun aRangeStopsAtTheHunkItStartedIn() {
        val a = splitDiff(diff)[0]
        // Index 8 is the second hunk's header: from line 7 (tail) down to line 10 stays at 7.
        assertEquals(7..7, selectRange(a.lines, 7, 10))
        assertEquals(2..5, selectRange(a.lines, 2, 5))
        // Upwards too, and in order.
        assertEquals(3..6, selectRange(a.lines, 6, 3))
        assertEquals(9..11, selectRange(a.lines, 9, 20))
    }

    // ---- Comments in place --------------------------------------------------------------------

    @Test
    fun commentsGoUnderTheirLines() {
        val a = splitDiff(diff)[0]
        val placed = placeComments(
            a,
            listOf(
                ReviewComment(path = "src/a.kt", line = 12, body = "on added"),
                ReviewComment(path = "src/a.kt", line = 11, old = true, body = "on removed"),
                ReviewComment(path = "src/a.kt", line = 10, outdated = true, body = "stale"),
                ReviewComment(path = "src/a.kt", line = 999, body = "not shown"),
                ReviewComment(path = "other.kt", line = 12, body = "elsewhere"),
            ),
        )
        assertEquals(setOf("on added"), placed.byLine[5]!!.map { it.body }.toSet())
        assertEquals(setOf("on removed"), placed.byLine[2]!!.map { it.body }.toSet())
        assertEquals(listOf("stale", "not shown"), placed.loose.map { it.body })
    }

    // ---- Markdown -----------------------------------------------------------------------------

    @Test
    fun markdownBlocks() {
        val blocks = parseMarkdown("# Title\n\nSome **bold** text\nsecond line\n\n- one\n- [x] two\n\n```kotlin\nval x = 1\n```\n")
        assertTrue(blocks[0] is HeadingBlock)
        assertEquals(1, (blocks[0] as HeadingBlock).level)
        assertTrue(blocks[1] is ParagraphBlock)
        val list = blocks[2] as ListBlock
        assertEquals(listOf(null, true), list.items.map { it.checked })
        val code = blocks[3] as CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
    }

    @Test
    fun markdownInline() {
        val spans = parseInline("a **b** `c` [d](https://x.dev) snake_case_name")
        assertEquals(true, spans.first { it.text == "b" }.bold)
        assertEquals(true, spans.first { it.text == "c" }.code)
        assertEquals("https://x.dev", spans.first { it.text == "d" }.href)
        // An underscore inside a word is not emphasis.
        assertTrue(spans.joinToString("") { it.text }.endsWith("snake_case_name"))
        assertFalse(spans.any { it.italic == true })
    }

    @Test
    fun nestedListsAndHtmlComments() {
        val blocks = parseMarkdown("<!-- hidden -->\n1. first\n   - inner\n2. second\n")
        assertEquals(1, blocks.size)
        val list = blocks[0] as ListBlock
        assertTrue(list.ordered)
        assertEquals(2, list.items.size)
        assertNotNull(list.items[0].blocks.filterIsInstance<ListBlock>().firstOrNull())
    }
}
