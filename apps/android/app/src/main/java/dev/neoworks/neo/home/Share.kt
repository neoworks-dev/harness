// What another app shares into neo (the Android share sheet): text or a link, pictures, or both.
// It opens a new chat with the text in the input and the pictures attached, for the user to say
// what to do with them and send.
package dev.neoworks.neo.home

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Shared text (a link, a passage) and pictures, as the new chat's input starts with them. [cwd]:
 * the folder the new chat works in, when the share says (GitHub's page sends its repository's).
 */
data class Shared(
    val text: String,
    val images: List<Uri> = emptyList(),
    val cwd: String? = null,
    /** With [cwd]: the computer it is on. */
    val machine: String? = null,
)

/** What waits to go into a chat's input, by chat: GitHub's page sends there. */
class Drafts {
    private val _flow = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Shared>>(emptyMap())
    val flow: kotlinx.coroutines.flow.StateFlow<Map<String, Shared>> = _flow

    /** Adds to what waits for [session] (sent twice before the chat took it: both). */
    fun put(session: String, shared: Shared) {
        val before = _flow.value[session]
        val next = if (before == null) shared else Shared("${before.text}\n\n${shared.text}", before.images + shared.images)
        _flow.value = _flow.value + (session to next)
    }

    fun taken(session: String) {
        _flow.value = _flow.value - session
    }
}

/** The share in [intent] (ACTION_SEND, ACTION_SEND_MULTIPLE), or null when it isn't one or is empty. */
fun sharedOf(intent: Intent): Shared? {
    val images = when (intent.action) {
        Intent.ACTION_SEND ->
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> return null
    }
    val text = sharedText(
        intent.getStringExtra(Intent.EXTRA_SUBJECT),
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
    )
    if (text.isEmpty() && images.isEmpty()) return null
    // The manifest takes text and pictures only (image/*), so every stream is a picture.
    return Shared(text, images)
}

/**
 * The text a share starts the input with: its subject over its text, the subject left out when the
 * text already holds it (a page's title shared with "title — link" does).
 */
fun sharedText(subject: String?, text: String?): String {
    val body = text?.trim().orEmpty()
    val title = subject?.trim().orEmpty()
    return when {
        title.isEmpty() -> body
        body.isEmpty() -> title
        body.contains(title) -> body
        else -> "$title\n$body"
    }
}
