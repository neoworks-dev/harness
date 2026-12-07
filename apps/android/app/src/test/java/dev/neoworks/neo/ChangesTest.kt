package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.SessionChange
import dev.neoworks.neo.session.changeList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangesTest {
    private fun file(path: String, added: Int, removed: Int) = SessionChange(path, added, removed)

    @Test
    fun foldersAreRelativeToWhatAllTheFilesShare() {
        val list = changeList(
            listOf(
                file("/w/app/src/a.kt", 3, 1),
                file("/w/app/src/ui/b.kt", 1, 0),
                file("/w/app/test/c.kt", 2, 2),
            ),
        )
        assertEquals("/w/app", list.root)
        assertEquals(listOf("a.kt", "b.kt", "c.kt"), list.rows.map { it.name })
        assertEquals(listOf("src", "src/ui", "test"), list.rows.map { it.folder })
        assertEquals(6, list.added)
        assertEquals(3, list.removed)
    }

    @Test
    fun oneFileOrOneFolderLeavesNoFolderOnTheRows() {
        val one = changeList(listOf(file("/w/a.kt", 1, 1)))
        assertEquals("/w", one.root)
        assertEquals("", one.rows[0].folder)
        val same = changeList(listOf(file("/w/x/a.kt", 1, 1), file("/w/x/b.kt", 1, 1)))
        assertEquals(listOf("", ""), same.rows.map { it.folder })
        assertEquals("/w/x", same.root)
    }

    @Test
    fun filesInUnrelatedFoldersKeepTheirWholeFolder() {
        val list = changeList(listOf(file("/a/x.kt", 1, 0), file("/b/y.kt", 1, 0)))
        assertEquals("", list.root)
        assertEquals(listOf("/a", "/b"), list.rows.map { it.folder }.map { "/" + it.trim('/') })
    }

    @Test
    fun theBarsAreRelativeToTheBiggestChangeAndSplitByAddedAndRemoved() {
        val list = changeList(listOf(file("/w/big.kt", 30, 10), file("/w/small.kt", 1, 1), file("/w/none.kt", 0, 0)))
        val (big, small, none) = list.rows
        assertEquals(0.75f, big.addedShare, 0.001f)
        assertEquals(0.25f, big.removedShare, 0.001f)
        // A small change keeps a bar that can be seen.
        assertTrue(small.addedShare + small.removedShare >= 0.06f - 0.001f)
        assertEquals(small.addedShare, small.removedShare, 0.001f)
        assertEquals(0f, none.addedShare + none.removedShare, 0f)
    }

    @Test
    fun noFilesIsAnEmptyList() {
        val list = changeList(emptyList())
        assertTrue(list.rows.isEmpty())
        assertEquals(0, list.added + list.removed)
    }

    @Test
    fun theDaemonsAnswersAreReadAndMatchedToTheirRequests() {
        val changes = Incoming.parse(
            """{"topic":"session.changes_result","id":"7","payload":{"files":[{"path":"/w/a.kt","added":2,"removed":1,"created":true}]}}""",
        ) as Incoming.ChangesResult
        assertEquals("7", changes.replyTo)
        assertEquals(SessionChange("/w/a.kt", 2, 1, created = true), changes.files.single())

        val change = Incoming.parse(
            """{"topic":"session.change_result","id":"8","payload":{"session":"s","path":"/w/a.kt","lines":[{"kind":"hunk","text":"@@"},{"kind":"add","text":"x","new":1}]}}""",
        ) as Incoming.ChangeResult
        assertEquals("8", change.replyTo)
        assertEquals(listOf("hunk", "add"), change.lines.map { it.kind })

        // The context breakdown and a branch are replies too.
        val context = Incoming.parse("""{"topic":"session.context_result","id":"9","payload":{"since":"start"}}""")
        assertEquals("9", context?.replyTo)
    }
}
