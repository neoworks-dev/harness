package dev.neoworks.neo

import dev.neoworks.neo.github.Kind
import dev.neoworks.neo.github.chatRef
import dev.neoworks.neo.github.chatRefs
import dev.neoworks.neo.github.repoOfUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRefTest {
    @Test
    fun anItemGoesToTheChatAsItsNameTitleAndAddress() {
        assertEquals(
            "Pull request o/r#7: Faster builds\nhttps://github.com/o/r/pull/7",
            chatRef("o/r", Kind.Pr, 7, " Faster builds "),
        )
        assertEquals("Issue #3", chatRef(null, Kind.Issue, 3, ""))
    }

    @Test
    fun severalGoInTheOrderPickedBlankLinesBetween() {
        assertEquals(
            "Issue o/r#2: B\nhttps://github.com/o/r/issues/2\n\nIssue o/r#1: A\nhttps://github.com/o/r/issues/1",
            chatRefs("o/r", Kind.Issue, listOf(2L to "B", 1L to "A")),
        )
    }

    @Test
    fun theRepositoryIsReadFromAnItemsAddress() {
        assertEquals("o/r", repoOfUrl("https://github.com/o/r/issues/12"))
        assertEquals("o/r", repoOfUrl("https://github.com/o/r/pull/3#discussion"))
        assertNull(repoOfUrl("https://example.com/o/r/issues/1"))
    }
}
