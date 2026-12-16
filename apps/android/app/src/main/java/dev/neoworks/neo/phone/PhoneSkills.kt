// The skills the phone brings to the agent: instructions for the work a phone chat is mostly
// about, as short files in assets/skills (the terminal's are in apps/term/skills). The agent
// reads each one's description in the phone's line and loads the text when its work fits.
package dev.neoworks.neo.phone

import android.content.Context

/** A skill's name (its file is assets/skills/<name>.md) and when to load it. */
data class SkillEntry(val name: String, val description: String)

val PHONE_SKILL_ENTRIES = listOf(
    SkillEntry("answering", "Talking with the user on a phone: short answers, plain words, when to ask and when to just do it"),
    SkillEntry("research", "Finding something out: searching the web, reading sources, answering briefly with them"),
    SkillEntry("computer", "Work on the user's computer while they are away from it: files, software, settings, finding out why something doesn't work"),
    SkillEntry("phone", "The phone's own tools: putting up a notification, asking the user for a photo or a file"),
)

/** The phone's skills with their text; one whose file is missing or empty is left out. */
fun phoneSkills(context: Context): List<PhoneSkill> = PHONE_SKILL_ENTRIES.mapNotNull { entry ->
    val text = runCatching {
        context.assets.open("skills/${entry.name}.md").bufferedReader().use { it.readText() }
    }.getOrNull()?.trim()
    if (text.isNullOrEmpty()) null else PhoneSkill(entry.name, entry.description, text)
}
