package dev.neoworks.neo

import dev.neoworks.neo.home.sharedText
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareTest {
    @Test
    fun aSharedPageIsItsTitleOverItsLink() {
        assertEquals("A post\nhttps://x.dev/p", sharedText("A post", "https://x.dev/p"))
        // Already in the text: not twice.
        assertEquals("A post — https://x.dev/p", sharedText("A post", "A post — https://x.dev/p"))
        assertEquals("just text", sharedText(null, "  just text "))
        assertEquals("only a subject", sharedText("only a subject", null))
        assertEquals("", sharedText(" ", ""))
    }
}
