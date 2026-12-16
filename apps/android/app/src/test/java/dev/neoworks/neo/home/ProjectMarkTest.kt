package dev.neoworks.neo.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectMarkTest {
    @Test
    fun initialsTakeTheFirstTwoWords() {
        assertEquals("NH", initials("neoworks-harness"))
        assertEquals("BG", initials("better-github-ui"))
        assertEquals("MA", initials("myApp"))
        assertEquals("D", initials("drift"))
        assertEquals("?", initials("--"))
    }

    @Test
    fun folderIsTheParentsName() {
        assertEquals("neoworks", folderOf("/home/moritz/Documents/neoworks/neoworks-harness"))
        assertEquals("~", folderOf("/home/moritz/kit/"))
        assertNull(folderOf("/kit"))
    }
}
