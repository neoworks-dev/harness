package dev.neoworks.neo

import dev.neoworks.neo.protocol.SlashCommand
import dev.neoworks.neo.session.slashSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashTest {
    private fun names(text: String, extra: List<SlashCommand> = emptyList()) = slashSuggestions(text, extra).map { it.name }

    @Test
    fun onlyASlashWordAtTheStartOpensTheMenu() {
        assertTrue(names("hello").isEmpty())
        assertTrue(names("/model sonnet").isEmpty())
        assertTrue(names("a /model").isEmpty())
        assertTrue(names("/").contains("clear"))
    }

    @Test
    fun namesStartingWithTheWordComeFirst() {
        assertEquals(listOf("clear", "claude", "codex", "cd"), names("/c").take(4))
        assertEquals("model", names("/mo").first())
        assertTrue(names("/ount").contains("accounts"))
    }

    @Test
    fun theHarnessesCommandsJoinButTheDaemonsWin() {
        val extra = listOf(SlashCommand("review", "review the diff"), SlashCommand("clear", "the harness's own clear"))
        assertEquals(listOf("review"), names("/rev", extra))
        assertEquals(1, slashSuggestions("/clear", extra).count { it.name == "clear" })
        assertEquals("clear the agent's context, keep the chat", slashSuggestions("/clear", extra).first().description)
    }
}
