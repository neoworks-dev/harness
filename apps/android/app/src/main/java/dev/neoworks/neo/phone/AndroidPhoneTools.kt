// The phone's tools for the agent, none of which needs a permission the app doesn't have:
//
//   notify      puts up a notification (the notification permission the app already asks for)
//   pick_photo  the user picks a photo in the system's photo picker, which hands over only that one
//   pick_file   the same for any file, in the system's file picker
//
// A picked file is uploaded to the computer the agent runs on, into its asset store, and the agent
// gets its path there and its asset handle.
package dev.neoworks.neo.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.neoworks.neo.R
import dev.neoworks.neo.assets.Assets
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The biggest file handed to an agent: what the daemon takes in one frame comfortably. */
const val MAX_PICK_BYTES = 20L * 1024 * 1024

/** The tool names and what an agent is told about them. */
val PHONE_TOOL_SPECS = listOf(
    ToolSpec(
        "notify",
        "Puts up a notification on the user's phone. Use it when the user isn't looking at the chat and " +
            "needs to know: a long task is done, you are stuck and need an answer. One notification per piece of news.",
        objectSchema(
            mapOf(
                "title" to property("string", "The news, in a few words."),
                "text" to property("string", "One more line, if the title isn't enough."),
            ),
            required = listOf("title"),
        ),
    ),
    ToolSpec(
        "pick_photo",
        "Asks the user to choose a photo on their phone and hands it to you as a file (its path on the computer and an " +
            "asset handle). Waits for them; they may say not now.",
        objectSchema(mapOf("prompt" to property("string", "What you want a photo of, shown to the user."))),
    ),
    ToolSpec(
        "pick_file",
        "Asks the user to choose a file on their phone (a PDF, a document…) and hands it to you as a file (its path on " +
            "the computer and an asset handle). Waits for them; they may say not now.",
        objectSchema(
            mapOf(
                "prompt" to property("string", "What you want the file for, shown to the user."),
                "type" to property("string", "A MIME type to narrow what they can choose, e.g. application/pdf."),
            ),
        ),
    ),
)

/**
 * Reads [input] up to [max] bytes; null when there is more, so a huge file is never held in memory
 * whole.
 */
fun readLimited(input: InputStream, max: Long): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return out.toByteArray()
        total += n
        if (total > max) return null
        out.write(buffer, 0, n)
    }
}

/** A size for the agent to read: 2.1 MB, 340 KB. */
fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(java.util.Locale.ROOT, bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** [computer] is the name of the computer these tools belong to, shown where the user is asked. */
class AndroidPhoneTools(
    private val context: Context,
    private val requests: PhoneRequests,
    private val assets: Assets,
    private val computer: () -> String,
) : PhoneTools {
    override val specs: List<ToolSpec> = PHONE_TOOL_SPECS

    private val askIds = AtomicInteger()

    override suspend fun run(tool: String, args: JsonObject): ToolOutcome = when (tool) {
        "notify" -> notify(args)
        "pick_photo" -> pick(PickKind.Photo, args)
        "pick_file" -> pick(PickKind.File, args)
        else -> ToolOutcome("The phone has no tool \"$tool\".", error = true)
    }

    private fun text(args: JsonObject, key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun notify(args: JsonObject): ToolOutcome {
        val title = text(args, "title") ?: return ToolOutcome("notify needs a title.", error = true)
        val shown = PhoneNotes.send(context, title, text(args, "text"))
        return if (shown) {
            ToolOutcome("The notification is on the user's phone.")
        } else {
            ToolOutcome("The user has notifications from this app switched off, so nothing was shown. Tell them in the chat instead.", error = true)
        }
    }

    private suspend fun pick(kind: PickKind, args: JsonObject): ToolOutcome {
        val photo = kind == PickKind.Photo
        val prompt = text(args, "prompt")
        // On screen, the user sees the request at once. Away from it, a notification says it waits.
        val tag = "pick-${askIds.incrementAndGet()}"
        val onScreen = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (!onScreen) {
            val title = context.getString(if (photo) R.string.pick_photo_title else R.string.pick_file_title)
            val fallback = context.getString(if (photo) R.string.pick_photo_default else R.string.pick_file_default)
            PhoneNotes.asking(context, tag, title, prompt ?: fallback)
        }
        val answer = try {
            requests.ask(kind, prompt, if (photo) null else text(args, "type"), computer())
        } finally {
            PhoneNotes.clear(context, tag)
        }
        val picked = answer
            ?: return ToolOutcome("The user chose not to send ${if (photo) "a photo" else "a file"} now. Carry on without it, and don't ask again right away.")

        val uri = Uri.parse(picked)
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        }
        if ((size ?: 0L) > MAX_PICK_BYTES) return tooBig()
        val bytes = resolver.openInputStream(uri)?.use { readLimited(it, MAX_PICK_BYTES) }
            ?: return if (size == null) tooBig() else ToolOutcome("The phone couldn't read what the user picked.", error = true)
        val mime = resolver.getType(uri)
        val asset = assets.upload(bytes, name, mime)
        val what = if (photo) "a photo" else "a file"
        val label = listOfNotNull(asset.name ?: name, asset.mime ?: mime, sizeLabel(asset.size ?: bytes.size.toLong())).joinToString(", ")
        return ToolOutcome(
            "The user chose $what ($label). It is stored on the computer at ${asset.path} (${asset.handle}).",
            structured = buildJsonObject {
                put("asset", asset.handle)
                put("path", asset.path)
                (asset.name ?: name)?.let { put("name", it) }
                (asset.mime ?: mime)?.let { put("mime", it) }
                put("size", asset.size ?: bytes.size.toLong())
            },
        )
    }

    private fun tooBig() = ToolOutcome("What the user picked is larger than ${sizeLabel(MAX_PICK_BYTES)}; ask for a smaller one.", error = true)
}
