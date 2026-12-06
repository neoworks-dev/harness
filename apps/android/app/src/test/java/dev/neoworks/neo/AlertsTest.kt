package dev.neoworks.neo

import dev.neoworks.neo.github.Check
import dev.neoworks.neo.github.Comment
import dev.neoworks.neo.github.Detail
import dev.neoworks.neo.github.Review
import dev.neoworks.neo.github.alertsOf
import dev.neoworks.neo.github.mentions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertsTest {
    private val pr = Detail(kind = "pr", number = 7, title = "Fix it", author = "me")

    private fun texts(before: Detail?, after: Detail) = alertsOf(before, after, "me").map { it.text }

    @Test
    fun aPageSeenForTheFirstTimeSaysNothing() {
        assertEquals(emptyList<String>(), texts(null, pr.copy(checks = listOf(Check("ci", "fail")))))
    }

    @Test
    fun checksOnTheUsersPullRequestFailingAndPassingAgain() {
        val running = pr.copy(checks = listOf(Check("ci", "pending")))
        val failed = pr.copy(checks = listOf(Check("ci", "fail")))
        val passed = pr.copy(checks = listOf(Check("ci", "pass")))
        assertEquals(listOf("Check failed: ci"), texts(running, failed))
        // Still failing: said once.
        assertEquals(emptyList<String>(), texts(failed, failed))
        assertEquals(listOf("Checks passed"), texts(failed, passed))
        // Someone else's pull request: not the user's checks.
        assertEquals(emptyList<String>(), texts(running.copy(author = "x"), failed.copy(author = "x")))
    }

    @Test
    fun reviewsRequestsAndMentions() {
        val reviewed = pr.copy(reviews = listOf(Review("ann", 1, "APPROVED"), Review("me", 2, "COMMENTED")))
        assertEquals(listOf("ann approved"), texts(pr, reviewed))
        val issue = Detail(kind = "issue", number = 3, author = "x")
        val asked = Detail(kind = "pr", number = 4, author = "x", reviewers = listOf("Me"))
        assertEquals(listOf("Your review is requested"), texts(asked.copy(reviewers = emptyList()), asked))
        val mentioned = issue.copy(comments = listOf(Comment(id = 1, author = "bob", body = "cc @me please")))
        assertEquals(listOf("bob mentioned you"), texts(issue, mentioned))
    }

    @Test
    fun aMentionIsTheWholeName() {
        assertTrue(mentions("thanks @me!", "me"))
        assertFalse(mentions("thanks @meow", "me"))
        assertFalse(mentions("mail me@me.dev", "me"))
    }
}
