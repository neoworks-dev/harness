// The / menu: the daemon's own commands (as the terminal app lists them, apps/term/src/menu.rs)
// and the ones the session's harness offers (commands_available). The daemon's win on a name
// clash. Picking one puts `/name ` in the field; it is sent as typed text.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.SlashCommand

val DAEMON_COMMANDS: List<SlashCommand> = listOf(
    SlashCommand("clear", "clear the agent's context, keep the chat"),
    SlashCommand("new", "start a new session in this directory"),
    SlashCommand("model", "show or set the model", "[harness] [model]"),
    SlashCommand("effort", "show or set the reasoning effort", "[harness] [level]"),
    SlashCommand("mode", "show or set the agent mode", "[harness] [mode]"),
    SlashCommand("harness", "switch this session's agent", "[neo|claude|codex]"),
    SlashCommand("approvals", "ask, review each edit, accept edits, or auto", "[ask|review|edits|auto]"),
    SlashCommand("claude", "give a task to Claude Code", "<task>"),
    SlashCommand("codex", "give a task to Codex", "<task>"),
    SlashCommand("resume", "continue an earlier Claude Code / Codex conversation", "[claude|codex]"),
    SlashCommand("cd", "move this session to another directory", "[dir]"),
    SlashCommand("title", "write the session's title again"),
    SlashCommand("settings", "your settings, for every session", "[setting [value]]"),
    SlashCommand("safesearch", "what web search may return", "[strict|moderate|off]"),
    SlashCommand("system-prompt", "your words in every agent's system prompt", "[text|clear]"),
    SlashCommand("surface", "open a surface file, close one", "[name | close name]"),
    SlashCommand("plugin", "marketplaces and plugins"),
    SlashCommand("login", "add an API key or an account", "[provider]"),
    SlashCommand("logout", "remove a login", "[provider]"),
    SlashCommand("accounts", "list what is logged in"),
)

/**
 * The commands to offer while [text] is being typed: none unless it is a single `/word` at the
 * start (no space yet). Names starting with the word come first, then names containing it.
 */
fun slashSuggestions(text: String, harnessCommands: List<SlashCommand>): List<SlashCommand> {
    if (!text.startsWith("/") || text.any { it.isWhitespace() }) return emptyList()
    val word = text.drop(1).lowercase()
    val daemon = DAEMON_COMMANDS.mapTo(HashSet()) { it.name }
    val all = DAEMON_COMMANDS + harnessCommands.filter { it.name !in daemon }.distinctBy { it.name }
    val starts = all.filter { it.name.lowercase().startsWith(word) }
    val contains = all.filter { it !in starts && word.isNotEmpty() && word in it.name.lowercase() }
    return starts + contains
}
