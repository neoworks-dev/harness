// What the phone knows about the desktop: the remote listener's URL and its token, from the
// pairing link `bun run pair` shows: neo://pair?url=ws%3A%2F%2F100.x.y.z%3A7710&token=…
package dev.neoworks.neo.pairing

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import dev.neoworks.neo.protocol.NeoJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

data class Pairing(
    /** ws://host:port, no trailing slash. */
    val url: String,
    val token: String,
) {
    /** Base for OkHttp, which takes ws:// and http:// alike: `${httpUrl}/bus`, `${httpUrl}/assets/<id>`. */
    val httpUrl: String get() = url.replaceFirst(Regex("^ws"), "http")

    /** Where an asset:// handle's bytes are, with the token as the listener accepts it on GET. */
    fun assetUrl(handle: String): String? {
        if (!handle.startsWith("asset://")) return null
        return "$httpUrl/assets/${handle.removePrefix("asset://")}?token=$token"
    }

    companion object {
        /** Parses a pairing link; null when it isn't one. */
        fun parse(link: String): Pairing? {
            val uri = runCatching { Uri.parse(link.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "neo" || uri.host != "pair") return null
            return of(uri.getQueryParameter("url"), uri.getQueryParameter("token"))
        }

        /** From the link's two parts; also what tests use, since Uri needs Android. */
        fun of(url: String?, token: String?): Pairing? {
            if (url == null || token == null || token.length < 32) return null
            if (!url.startsWith("ws://") && !url.startsWith("wss://")) return null
            return Pairing(url.trimEnd('/'), token)
        }
    }
}

/** A computer the phone is paired with: its pairing and what the user calls it. */
@Serializable
data class Paired(val url: String, val token: String, val name: String) {
    val pairing: Pairing get() = Pairing(url, token)
}

/** The name a computer gets when paired: its host (the Tailscale address, or a name). */
fun defaultName(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url

/**
 * The computers in the app's private preferences, in the order they were paired. A pairing again
 * with a known address replaces its token and keeps its name.
 */
fun withPairing(list: List<Paired>, pairing: Pairing): List<Paired> {
    val known = list.indexOfFirst { it.url == pairing.url }
    if (known < 0) return list + Paired(pairing.url, pairing.token, defaultName(pairing.url))
    return list.mapIndexed { i, p -> if (i == known) p.copy(token = pairing.token) else p }
}

/** Keeps the paired computers in the app's private preferences. */
class PairingStore(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    /** Every paired computer; the one pairing of an older app is the first. */
    fun all(): List<Paired> {
        val saved = prefs.getString("machines", null)?.let { text ->
            runCatching { NeoJson.decodeFromString(ListSerializer(Paired.serializer()), text) }.getOrNull()
        }
        if (saved != null) return saved
        val old = Pairing.of(prefs.getString("url", null), prefs.getString("token", null)) ?: return emptyList()
        return listOf(Paired(old.url, old.token, defaultName(old.url)))
    }

    fun save(list: List<Paired>) = prefs.edit {
        remove("url")
        remove("token")
        putString("machines", NeoJson.encodeToString(ListSerializer(Paired.serializer()), list))
    }
}
