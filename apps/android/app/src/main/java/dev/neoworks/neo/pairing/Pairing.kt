// What the phone knows about the desktop: the remote listener's URL and its token, from the
// pairing link `bun run pair` shows: neo://pair?url=ws%3A%2F%2F100.x.y.z%3A7710&token=…
package dev.neoworks.neo.pairing

import android.content.Context
import android.net.Uri
import androidx.core.content.edit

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

/** Keeps the pairing in the app's private preferences. */
class PairingStore(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    fun load(): Pairing? = Pairing.of(prefs.getString("url", null), prefs.getString("token", null))

    fun save(pairing: Pairing) = prefs.edit {
        putString("url", pairing.url)
        putString("token", pairing.token)
    }

    fun clear() = prefs.edit { clear() }
}
