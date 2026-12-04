// Pictures between the phone and the desktop. The view names images as the desktop knows them:
// an asset:// handle, a URL, or a file path on the desktop (a screenshot the agent read, an image
// the user attached there). The phone can only fetch the daemon's /assets, so a path is first
// copied into the asset store (asset.put {path}) and loaded from there. Uploads go the other way:
// asset.put {data}, and session.input takes the stored file's desktop path.
package dev.neoworks.neo.assets

import android.util.Base64
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.pairing.PairingStore
import dev.neoworks.neo.protocol.Asset
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import java.util.concurrent.ConcurrentHashMap

/** How an image's src is reached from the phone. */
sealed interface ImageSource {
    data class Url(val url: String) : ImageSource
    data class Handle(val handle: String) : ImageSource
    /** A file on the desktop: copy it into the asset store first. */
    data class DesktopPath(val path: String) : ImageSource
    data object Unreachable : ImageSource

    companion object {
        fun of(src: String): ImageSource = when {
            src.startsWith("asset://") -> Handle(src)
            src.startsWith("https://") || src.startsWith("http://") || src.startsWith("data:image/") -> Url(src)
            src.startsWith("file://") -> DesktopPath(src.removePrefix("file://"))
            src.startsWith("/") -> DesktopPath(src)
            else -> Unreachable
        }
    }
}

class Assets(private val bus: BusClient, private val pairings: PairingStore) {
    /** Desktop path → its handle; a path keeps its handle while the app runs. */
    private val handles = ConcurrentHashMap<String, String>()

    /** A URL the phone can load for an image's src, or null when it can't be had. */
    suspend fun imageUrl(src: String): String? {
        val pairing = pairings.load() ?: return null
        return when (val source = ImageSource.of(src)) {
            is ImageSource.Url -> source.url
            is ImageSource.Handle -> pairing.assetUrl(source.handle)
            is ImageSource.DesktopPath -> {
                val handle = handles[source.path] ?: copyIn(source.path)?.also { handles[source.path] = it } ?: return null
                pairing.assetUrl(handle)
            }
            ImageSource.Unreachable -> null
        }
    }

    private suspend fun copyIn(path: String): String? {
        val reply = runCatching { bus.request { Outgoing.assetPutPath(it, path) } }.getOrNull()
        return (reply as? Incoming.AssetInfo)?.asset?.handle
    }

    /** Stores bytes from the phone on the desktop; throws when the daemon refuses. */
    suspend fun upload(bytes: ByteArray, name: String?, mime: String?): Asset {
        val data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val reply = bus.request(timeoutMs = 60_000) { Outgoing.assetPutData(it, data, name, mime) }
        return (reply as? Incoming.AssetInfo)?.asset ?: error("the desktop did not store the picture")
    }
}
