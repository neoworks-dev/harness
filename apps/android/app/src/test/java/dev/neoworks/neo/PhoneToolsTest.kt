package dev.neoworks.neo

import dev.neoworks.neo.phone.MAX_PICK_BYTES
import dev.neoworks.neo.phone.PHONE_SKILL_ENTRIES
import dev.neoworks.neo.phone.PHONE_TOOL_SPECS
import dev.neoworks.neo.phone.PhoneRequests
import dev.neoworks.neo.phone.PickKind
import dev.neoworks.neo.phone.readLimited
import dev.neoworks.neo.phone.sizeLabel
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneToolsTest {
    /** The names the daemon accepts in a presence (protocol/schemas/presence.schema.json). */
    private val toolName = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val skillName = Regex("^[a-z][a-z0-9-]{0,31}$")

    @Test
    fun theToolsAndSkillsCarryNamesTheDaemonAccepts() {
        assertTrue(PHONE_TOOL_SPECS.isNotEmpty())
        PHONE_TOOL_SPECS.forEach {
            assertTrue(it.name, toolName.matches(it.name))
            assertTrue(it.description.isNotBlank())
        }
        assertEquals(PHONE_TOOL_SPECS.size, PHONE_TOOL_SPECS.map { it.name }.toSet().size)
        PHONE_SKILL_ENTRIES.forEach {
            assertTrue(it.name, skillName.matches(it.name))
            assertTrue(it.description.isNotBlank())
        }
    }

    @Test
    fun everySkillIsAFileWithTextAndEveryFileIsASkill() {
        val dir = File("src/main/assets/skills")
        assertTrue("the skills folder", dir.isDirectory)
        for (entry in PHONE_SKILL_ENTRIES) {
            val file = File(dir, "${entry.name}.md")
            assertTrue("${entry.name} has no file", file.isFile && file.readText().isNotBlank())
        }
        assertEquals(PHONE_SKILL_ENTRIES.map { "${it.name}.md" }.sorted(), dir.list()!!.sorted())
    }

    @Test
    fun aFileIsReadWholeUpToTheLimitAndNotBeyondIt() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        assertEquals(bytes.toList(), readLimited(ByteArrayInputStream(bytes), 200_000)!!.toList())
        assertNull(readLimited(ByteArrayInputStream(bytes), 199_999))
        assertEquals(0, readLimited(ByteArrayInputStream(ByteArray(0)), 10)!!.size)
        assertTrue(MAX_PICK_BYTES > 1024 * 1024)
    }

    @Test
    fun sizesReadAsAPersonWouldSayThem() {
        assertEquals("12 B", sizeLabel(12))
        assertEquals("340 KB", sizeLabel(340 * 1024L))
        assertEquals("2.5 MB", sizeLabel((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun aRequestWaitsForTheUserAndTheirAnswerIsWhatTheAgentGets() = runBlocking {
        val requests = PhoneRequests()
        val answer = async(start = CoroutineStart.UNDISPATCHED) { requests.ask(PickKind.Photo, "the plant", null, "work") }
        val waiting = requests.pending.value.single()
        assertEquals("the plant", waiting.prompt)
        assertEquals(PickKind.Photo, waiting.kind)
        assertEquals("work", waiting.computer)
        requests.answer(waiting, "content://media/1")
        assertEquals("content://media/1", answer.await())
        assertTrue(requests.pending.value.isEmpty())
    }

    @Test
    fun notNowIsANullAnswerAndClosesTheRequest() = runBlocking {
        val requests = PhoneRequests()
        val answer = async(start = CoroutineStart.UNDISPATCHED) { requests.ask(PickKind.File, null, "application/pdf", "home") }
        requests.answer(requests.pending.value.single(), null)
        assertNull(answer.await())
        assertTrue(requests.pending.value.isEmpty())
    }

    @Test
    fun aRequestWhoseAgentStoppedWaitingLeavesTheList() = runBlocking {
        val requests = PhoneRequests()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { requests.ask(PickKind.Photo, null, null, "work") }
        assertNotNull(requests.pending.value.singleOrNull())
        job.cancelAndJoin()
        assertTrue(requests.pending.value.isEmpty())
    }

    @Test
    fun requestsAreAnsweredOneByOneInTheOrderAsked() = runBlocking {
        val requests = PhoneRequests()
        val first = async(start = CoroutineStart.UNDISPATCHED) { requests.ask(PickKind.Photo, "a", null, "work") }
        val second = async(start = CoroutineStart.UNDISPATCHED) { requests.ask(PickKind.Photo, "b", null, "work") }
        yield()
        assertEquals(listOf("a", "b"), requests.pending.value.map { it.prompt })
        requests.answer(requests.pending.value.first(), "one")
        assertEquals("one", first.await())
        assertEquals(listOf("b"), requests.pending.value.map { it.prompt })
        requests.answer(requests.pending.value.first(), "two")
        assertEquals("two", second.await())
    }
}
