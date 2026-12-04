package dev.neoworks.neo

import dev.neoworks.neo.protocol.SessionUsage
import dev.neoworks.neo.session.contextFraction
import dev.neoworks.neo.session.formatCost
import dev.neoworks.neo.session.formatTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageTest {
    @Test
    fun `the context is the used share of the window, when both are known`() {
        assertEquals(0.25f, contextFraction(SessionUsage(contextUsed = 50_000, contextSize = 200_000))!!, 0.0001f)
        assertEquals(1f, contextFraction(SessionUsage(contextUsed = 300, contextSize = 200))!!, 0.0001f)
        assertNull(contextFraction(SessionUsage(contextUsed = 5)))
        assertNull(contextFraction(SessionUsage(contextUsed = 5, contextSize = 0)))
    }

    @Test
    fun `costs show cents under ten dollars, whole dollars above`() {
        assertEquals("$0.18", formatCost(0.1849))
        assertEquals("$4.20", formatCost(4.2))
        assertEquals("$13", formatCost(12.6))
    }

    @Test
    fun `tokens are short`() {
        assertEquals("950", formatTokens(950))
        assertEquals("12.3k", formatTokens(12_345))
        assertEquals("200k", formatTokens(200_000))
        assertEquals("1.2M", formatTokens(1_234_567))
        assertEquals("1M", formatTokens(1_000_000))
    }
}
