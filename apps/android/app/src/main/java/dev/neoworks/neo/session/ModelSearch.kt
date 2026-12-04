// Which models the picker shows. An agent can offer hundreds (neo: every provider's), so without a
// search it shows the agent's own: for a guest (Claude Code, Codex) the models without a provider
// prefix, the others reaching it through a proxy (`deepseek/deepseek-flash`); for neo, whose
// values all carry a provider, the ones of the current model's provider. The current model and the
// recently picked ones come first. A search looks through all of them.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.ConfigValue

/** The provider part of a model value (`openrouter/deepseek/x` → `openrouter/deepseek`); null without one. */
fun providerOf(value: String): String? = value.substringBeforeLast('/', "").ifEmpty { null }

/** A model's own name, without its provider. */
fun modelName(value: ConfigValue): String =
    if (value.name != value.value) value.name else value.value.substringAfterLast('/')

data class ModelGroup(val title: String?, val models: List<ConfigValue>)

/** Models to show for [query] (blank: the agent's own), the picked and recent ones first. */
fun modelChoices(
    values: List<ConfigValue>,
    current: String?,
    recent: List<String>,
    query: String,
    limit: Int = 60,
): List<ModelGroup> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isNotEmpty()) {
        val hits = values.filter { v ->
            val hay = "${v.value} ${v.name} ${v.description.orEmpty()}".lowercase()
            words.all { it in hay }
        }.take(limit)
        return hits.groupBy { providerOf(it.value) }.map { (provider, models) -> ModelGroup(provider ?: "Own", models) }
    }
    val byValue = values.associateBy { it.value }
    val first = (listOfNotNull(current) + recent).distinct().mapNotNull { byValue[it] }
    val prefixed = values.any { providerOf(it.value) != null }
    val unprefixed = values.any { providerOf(it.value) == null }
    val own = when {
        // A guest's own models carry no provider; the rest are reached through a proxy.
        prefixed && unprefixed -> values.filter { providerOf(it.value) == null }
        // Every model has a provider (neo): the current one's.
        prefixed -> current?.let(::providerOf)?.let { p -> values.filter { providerOf(it.value) == p } } ?: values.take(limit)
        else -> values
    }
    val rest = own.filter { it !in first }.take(limit)
    return listOfNotNull(
        first.takeIf { it.isNotEmpty() }?.let { ModelGroup("Current and recent", it) },
        rest.takeIf { it.isNotEmpty() }?.let { ModelGroup(null, it) },
    )
}
