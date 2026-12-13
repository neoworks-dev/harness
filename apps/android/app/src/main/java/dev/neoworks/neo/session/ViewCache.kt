// The last view of the chats opened lately: a chat opened again shows what it showed at once, as a
// stale view, until its new subscription's snapshot replaces it. The newest few are held in memory;
// with a folder, every one is also written there (when the chat is left, or the app is), so a chat
// opens into its last view after the app was closed too.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.NeoJson
import dev.neoworks.neo.protocol.ViewSnapshot
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

class ViewCache(
    /** Where views are written; null keeps them in memory only. */
    private val dir: File? = null,
    private val capacity: Int = 16,
    private val onDisk: Int = 64,
) {
    // Access order: the least recently used comes first and is dropped when full.
    private val held = LinkedHashMap<String, SessionView>(capacity, 0.75f, true)
    /** Held but not written since it last changed. */
    private val dirty = HashSet<String>()
    /** One file operation at a time, in the order they were asked for. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val io = CoroutineScope(SupervisorJob() + disk)

    /** The view held in memory under [key] (a session, or `session#agent`); null when none is. */
    @Synchronized
    fun get(key: String): SessionView? = held[key]

    /** The view last held under [key], in memory or else on disk; null when there is none. */
    suspend fun load(key: String): SessionView? = get(key) ?: withContext(disk) {
        val file = fileOf(key) ?: return@withContext null
        if (!file.exists()) return@withContext null
        // One written by an app that read views differently is dropped.
        runCatching { SessionView.of(NeoJson.decodeFromString(ViewSnapshot.serializer(), file.readText())) }
            .onFailure { file.delete() }
            .getOrNull()
    }

    @Synchronized
    fun put(key: String, view: SessionView) {
        if (held[key] === view) return
        held[key] = view
        dirty += key
        if (held.size > capacity) {
            val oldest = held.keys.first()
            // Written before it leaves memory, so the disk has it.
            if (oldest in dirty) write(oldest, held.getValue(oldest))
            held.remove(oldest)
            dirty -= oldest
        }
    }

    /** Writes what changed since it was last written, in the background; done when the job is. */
    fun flush(): Job {
        val toWrite = synchronized(this) { dirty.map { it to held.getValue(it) }.also { dirty.clear() } }
        return io.launch { toWrite.forEach { (key, view) -> writeNow(key, view) } }
    }

    /** Drops what is held of [session] (and its agents' views), once it is gone. */
    fun remove(session: String) {
        val gone: (String) -> Boolean = { it == session || it.startsWith("$session#") }
        synchronized(this) {
            held.keys.removeAll(gone)
            dirty.removeAll(gone)
        }
        val dir = dir ?: return
        io.launch { dir.listFiles()?.filter { keyOf(it)?.let(gone) == true }?.forEach { it.delete() } }
    }

    private fun write(key: String, view: SessionView) {
        io.launch { writeNow(key, view) }
    }

    private fun writeNow(key: String, view: SessionView) {
        val file = fileOf(key) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val snapshot = ViewSnapshot(
                session = view.session,
                agent = view.agent,
                seq = view.seq,
                items = view.items,
                before = view.before,
                surfaces = view.surfaces.values.toList(),
            )
            // Whole or not at all: a file cut short by a kill would just be dropped on load.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(NeoJson.encodeToString(ViewSnapshot.serializer(), snapshot))
            tmp.renameTo(file)
            prune()
        }
    }

    /** Keeps the [onDisk] written last. */
    private fun prune() {
        val files = dir?.listFiles { f -> f.name.endsWith(SUFFIX) } ?: return
        if (files.size <= onDisk) return
        files.sortedByDescending { it.lastModified() }.drop(onDisk).forEach { it.delete() }
    }

    private fun fileOf(key: String): File? = dir?.let { File(it, URLEncoder.encode(key, "UTF-8") + SUFFIX) }

    private fun keyOf(file: File): String? =
        file.name.takeIf { it.endsWith(SUFFIX) }?.removeSuffix(SUFFIX)?.let { URLDecoder.decode(it, "UTF-8") }

    private companion object {
        const val SUFFIX = ".json"
    }
}
