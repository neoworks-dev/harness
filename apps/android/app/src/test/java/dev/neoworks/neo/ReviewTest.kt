package dev.neoworks.neo

import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.session.REVIEW_CHANGES
import dev.neoworks.neo.session.ReviewComment
import dev.neoworks.neo.session.ReviewDraft
import dev.neoworks.neo.session.isEditReview
import dev.neoworks.neo.session.reviewArgs
import dev.neoworks.neo.session.splitAsk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewTest {
    private fun choose(option: String, label: String = option) = ButtonComponent(
        label = label,
        action = "neo.choose",
        args = buildJsonObject {
            put("id", "c_1")
            put("option", option)
        },
    )

    @Test
    fun `the answer carries the option, the summary and the review`() {
        val draft = ReviewDraft()
            .toggleRevert("/p/b.kt")
            .comment(ReviewComment("/p/a.kt", 3, null, "rename"))
            .comment(ReviewComment("/p/a.kt", null, "  old()", "why gone?"))
            .copy(note = "  close  ")
        val args = reviewArgs(choose("keep").args, REVIEW_CHANGES, draft)
        assertEquals(
            Json.parseToJsonElement(
                """{"id":"c_1","option":"changes","note":"close","review":{"revert":["/p/b.kt"],"comments":[
                {"path":"/p/a.kt","line":3,"body":"rename"},
                {"path":"/p/a.kt","body":"On the removed line `old()`: why gone?"}]}}""",
            ),
            args,
        )
    }

    @Test
    fun `an empty review is still a review, without a note`() {
        assertEquals(
            Json.parseToJsonElement("""{"id":"c_1","option":"keep","review":{}}"""),
            reviewArgs(choose("keep").args, "keep", ReviewDraft(note = " ")),
        )
    }

    @Test
    fun `viewed and revert toggle`() {
        val draft = ReviewDraft().toggleViewed("a").toggleViewed("b").toggleViewed("a").toggleRevert("c").toggleRevert("c")
        assertEquals(setOf("b"), draft.viewed)
        assertEquals(emptySet<String>(), draft.revert)
    }

    @Test
    fun `a question splits into what it shows and its options, each once`() {
        val diff = DiffComponent(path = "/p/a.kt")
        val described = RowComponent(children = listOf(choose("x", "X"), TextComponent()))
        val (preview, options) = splitAsk(
            StackComponent(children = listOf(diff, choose("keep"), choose("revert"), RowComponent(children = listOf(choose("changes"))), described)),
        )
        assertEquals(listOf(diff), preview)
        assertEquals(listOf("keep", "revert", "changes", "X"), options.map { it.button.label })
        assertTrue(isEditReview(preview, options))
    }

    @Test
    fun `a choice without diffs, or without request changes, is no review`() {
        val (preview, options) = splitAsk(StackComponent(children = listOf(choose("keep"), choose("revert"))))
        assertFalse(isEditReview(preview, options))
        val (preview2, options2) = splitAsk(StackComponent(children = listOf(DiffComponent(), choose("keep"))))
        assertFalse(isEditReview(preview2, options2))
    }
}
