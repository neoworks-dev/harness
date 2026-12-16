package dev.neoworks.neo.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun hueIsStableAndOnTheWheel() {
        assertEquals(projectHue("grove"), projectHue("grove"))
        listOf("kit", "native", "ibcornelsen", "neoworks-storage-mesh").forEach {
            val hue = projectHue(it)
            assertTrue(hue >= 0f && hue < 360f)
        }
    }

    @Test
    fun folderIsTheParentsName() {
        assertEquals("neoworks", folderOf("/home/moritz/Documents/neoworks/neoworks-harness"))
        assertEquals("~", folderOf("/home/moritz/kit/"))
        assertNull(folderOf("/kit"))
    }
}
