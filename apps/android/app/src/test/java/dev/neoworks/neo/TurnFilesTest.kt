package dev.neoworks.neo

import dev.neoworks.neo.protocol.NeoJson
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.folderOf
import dev.neoworks.neo.session.turnFilesOf
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class TurnFilesTest {
    /** The daemon's view of a chat turn that edited a file (fixtures/, shared with the renderers). */
    private val items: List<ViewItem> by lazy {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "fixtures/chat-turn/resolved.json") }
            .first { it.exists() }
        NeoJson.decodeFromString(ListSerializer(ViewItem.serializer()), file.readText())
    }

    @Test
    fun theDaemonsChangedFilesCardIsReadAsFiles() {
        val card = items.first { it.ref.startsWith("f") }
        val files = turnFilesOf(card)!!
        assertEquals(listOf("src/Header.tsx"), files.map { it.path })
        assertEquals(1, files[0].added)
        assertEquals(0, files[0].removed)
        assertEquals("neo.revert", files[0].revert.action)
    }

    @Test
    fun anyOtherItemIsNotOne() {
        assertNull(turnFilesOf(items.first { !it.ref.startsWith("f") }))
    }

    @Test
    fun aFilesFolderIsItsLastTwo() {
        assertEquals("…/neo/session", folderOf("/w/app/src/neo/session/Quiet.kt"))
        assertEquals("src", folderOf("src/Header.tsx"))
        assertNull(folderOf("README.md"))
    }
}
