// What an agent asked the user to pick on the phone and is waiting for: a photo or a file. The
// tools wait in [PhoneRequests.ask]; the screen shows [PhoneRequests.pending] and answers.
package dev.neoworks.neo.phone

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class PickKind { Photo, File }

/** An agent's wish: [prompt] says what for, [type] narrows a file to a MIME type; [computer] is whose agent asks. */
data class PickRequest(val id: Long, val kind: PickKind, val prompt: String?, val type: String?, val computer: String)

class PhoneRequests {
    private val ids = AtomicLong()
    private val answers = ConcurrentHashMap<Long, CompletableDeferred<String?>>()
    private val _pending = MutableStateFlow<List<PickRequest>>(emptyList())

    /** The requests waiting for the user, the oldest first. */
    val pending: StateFlow<List<PickRequest>> = _pending.asStateFlow()

    /**
     * Waits until the user picks (the content URI as a string) or says no (null). The request
     * is gone from [pending] when this returns or is cancelled.
     */
    suspend fun ask(kind: PickKind, prompt: String?, type: String?, computer: String): String? {
        val request = PickRequest(ids.incrementAndGet(), kind, prompt, type, computer)
        val answer = CompletableDeferred<String?>()
        answers[request.id] = answer
        _pending.update { it + request }
        try {
            return answer.await()
        } finally {
            answers.remove(request.id)
            _pending.update { it - request }
        }
    }

    /** The user's answer to [request]: what they picked, or null for not now. */
    fun answer(request: PickRequest, picked: String?) {
        answers[request.id]?.complete(picked)
    }
}
