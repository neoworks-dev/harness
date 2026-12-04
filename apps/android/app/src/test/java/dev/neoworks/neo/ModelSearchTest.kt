package dev.neoworks.neo

import dev.neoworks.neo.protocol.ConfigValue
import dev.neoworks.neo.session.modelChoices
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelSearchTest {
    private fun v(value: String, name: String = value) = ConfigValue(value, name)
    private fun shown(groups: List<dev.neoworks.neo.session.ModelGroup>) = groups.map { g -> g.title to g.models.map { it.value } }

    private val claude = listOf(v("default"), v("opus"), v("sonnet"), v("haiku"), v("deepseek/deepseek-flash"), v("z-ai/glm-5"))
    private val neo = listOf(
        v("openrouter/deepseek/flash"), v("openrouter/deepseek/pro"), v("openrouter/z-ai/glm-5"), v("anthropic/claude-opus"), v("openai/gpt-6"),
    )

    @Test
    fun aGuestShowsItsOwnModelsAndTheProxiedOnesOnlyInASearch() {
        assertEquals(
            listOf("Current and recent" to listOf("opus"), null to listOf("default", "sonnet", "haiku")),
            shown(modelChoices(claude, "opus", emptyList(), "")),
        )
        assertEquals(listOf("deepseek" to listOf("deepseek/deepseek-flash")), shown(modelChoices(claude, "opus", emptyList(), "deep")))
    }

    @Test
    fun neoShowsTheCurrentProvidersModelsWithRecentOnesFirst() {
        assertEquals(
            listOf(
                "Current and recent" to listOf("openrouter/deepseek/flash", "openai/gpt-6"),
                null to listOf("openrouter/deepseek/pro"),
            ),
            shown(modelChoices(neo, "openrouter/deepseek/flash", listOf("openai/gpt-6", "gone/model"), "")),
        )
    }

    @Test
    fun everyWordOfASearchMustMatch() {
        assertEquals(listOf("openrouter/z-ai" to listOf("openrouter/z-ai/glm-5")), shown(modelChoices(neo, null, emptyList(), "glm router")))
        assertEquals(emptyList<Any>(), shown(modelChoices(neo, null, emptyList(), "glm openai")))
    }
}
