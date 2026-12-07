package dev.neoworks.neo

import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.StepGroup
import dev.neoworks.neo.session.groupQuiet
import dev.neoworks.neo.session.isQuiet
import dev.neoworks.neo.session.looksOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietTest {
    private fun step(ref: String, label: String? = null, command: String? = null, state: String = "done") =
        ViewItem(ref = ref, kind = "tool", label = label, state = state, command = command, component = StackComponent(children = emptyList()))

    @Test
    fun commandsThatOnlyLookAreQuiet() {
        assertTrue(looksOnly("sed -n 1,40p src/a.kt"))
        assertTrue(looksOnly("cd /w && git status --short | head -20"))
        assertTrue(looksOnly("grep -rn foo src 2>/dev/null | wc -l"))
        assertTrue(looksOnly("gh issue view 12 -R o/r"))
        assertFalse(looksOnly("sed -i 's/a/b/' x"))
        assertFalse(looksOnly("./gradlew test"))
        assertFalse(looksOnly("git commit -m x"))
        assertFalse(looksOnly("echo hi > notes.txt"))
        assertFalse(looksOnly("find . -name '*.tmp' -delete"))
    }

    @Test
    fun readsAndSearchesAreQuietButNotWhileRunningOrFailed() {
        assertTrue(isQuiet(step("a", label = "Read SessionScreen.kt")))
        assertTrue(isQuiet(step("b", label = "claude: Grep foo")))
        assertFalse(isQuiet(step("c", label = "Edit a.kt")))
        assertFalse(isQuiet(step("d", command = "cat a", state = "running")))
        assertFalse(isQuiet(step("e", command = "cat a", state = "failed")))
    }

    @Test
    fun runsOfTwoOrMoreQuietStepsFold() {
        val items = listOf(
            step("1", command = "cat a"),
            step("2", label = "Edit a.kt"),
            step("3", command = "ls"),
            step("4", label = "Read b.kt"),
            step("5", command = "bun test"),
        )
        val groups = groupQuiet(items)
        assertEquals(4, groups.size)
        assertTrue(groups[0] is StepGroup.One)
        assertEquals(listOf("3", "4"), (groups[2] as StepGroup.Quiet).items.map { it.ref })
    }
}
