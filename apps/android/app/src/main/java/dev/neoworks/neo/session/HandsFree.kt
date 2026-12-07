// Hands-free voice mode of a chat: the agent's reply is read aloud when its turn ends, then the
// phone listens; what the user says is written out and sent once they pause (or tap the mic),
// and the round starts over with the next reply.
//
// One per open chat, made by the composer. It uses the composer's [Recorder], so the manual mic
// button and this never record at once, and it is released with the composer: leaving the chat
// (or the app) turns it off.
package dev.neoworks.neo.session

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the voice mode stands; [Off] is the only one where it does nothing by itself. */
enum class HandsFreePhase {
    Off,

    /** On, and waiting: for the agent's turn to end, or for a tap on the mic. */
    Waiting,

    /** Reading the agent's reply aloud. */
    Speaking,

    /** The microphone is open. */
    Listening,

    /** What was said is being written out (and then sent). */
    Sending,
}

class HandsFree(
    private val context: Context,
    private val scope: CoroutineScope,
    private val recorder: Recorder,
    /** Writes out a recording (base64, format); null when it failed. */
    private val transcribe: suspend (String, String) -> String?,
    /** Sends what was said as the user's message. */
    private val send: (String) -> Unit,
) {
    var phase by mutableStateOf(HandsFreePhase.Off)
        private set

    val on: Boolean get() = phase != HandsFreePhase.Off

    private var engine: TextToSpeech? = null
    private var engineReady = false
    private var saying: String? = null

    /** Bumped whenever the plan changes, so a callback of an earlier plan can tell it is stale. */
    private var round = 0
    private var job: Job? = null
    private var finishNow = false

    /** Turns it on. [listen] opens the microphone at once (the turn is over); else it waits for the turn. */
    fun enable(listen: Boolean) {
        if (on) return
        phase = HandsFreePhase.Waiting
        if (listen) listen()
    }

    fun disable() {
        round++
        job?.cancel()
        job = null
        recorder.stopQuietly()
        engine?.stop()
        saying = null
        phase = HandsFreePhase.Off
    }

    /** Disables it and gives the speech engine back. */
    fun release() {
        disable()
        engine?.shutdown()
        engine = null
        engineReady = false
    }

    /** The agent started a turn: whatever was being said or heard is over. */
    fun turnStarted() {
        if (phase == HandsFreePhase.Speaking || phase == HandsFreePhase.Listening) {
            stopTalkingAndListening()
            phase = HandsFreePhase.Waiting
        }
    }

    /** The agent's turn ended with [reply] (empty: nothing to say): read it, then listen. */
    fun turnEnded(reply: String) {
        if (phase != HandsFreePhase.Waiting) return
        if (reply.isBlank()) listen() else say(reply)
    }

    /** A tap on the mic: skips what is being read and listens; or ends listening and sends what was said. */
    fun tapMic() {
        when (phase) {
            HandsFreePhase.Off, HandsFreePhase.Sending -> Unit
            HandsFreePhase.Listening -> finishNow = true
            HandsFreePhase.Speaking, HandsFreePhase.Waiting -> {
                stopTalkingAndListening()
                listen()
            }
        }
    }

    private fun stopTalkingAndListening() {
        round++
        job?.cancel()
        job = null
        recorder.stopQuietly()
        engine?.stop()
        saying = null
    }

    private fun say(text: String) {
        val mine = ++round
        phase = HandsFreePhase.Speaking
        saying = text
        when {
            engineReady -> speakNow(text, mine)
            // Starting the engine takes a moment; it speaks what is wanted once it is up.
            engine == null -> engine = TextToSpeech(context) { status ->
                // The engine reports from wherever it likes; the rest is the main thread's.
                scope.launch { engineStarted(status == TextToSpeech.SUCCESS) }
            }
        }
    }

    private fun engineStarted(ok: Boolean) {
        if (ok) {
            engineReady = true
            engine?.language = Locale.getDefault()
            engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = spoken(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = spoken(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = spoken(utteranceId)
            })
        } else {
            engine?.shutdown()
            engine = null
        }
        if (phase != HandsFreePhase.Speaking) return
        val text = saying
        // No voice on this phone: carry on to the listening.
        if (!ok || text == null) listen() else speakNow(text, round)
    }

    private fun speakNow(text: String, mine: Int) {
        val result = engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply-$mine")
        if (result != TextToSpeech.SUCCESS) scope.launch { if (round == mine) listen() }
    }

    /** An utterance ended (or failed): when it is the current one, the phone listens. */
    private fun spoken(utteranceId: String?) {
        val mine = utteranceId?.removePrefix("reply-")?.toIntOrNull() ?: return
        scope.launch { if (round == mine && phase == HandsFreePhase.Speaking) listen() }
    }

    /** Opens the microphone, and ends it when the user has said something and paused. */
    private fun listen() {
        if (!on) return
        job?.cancel()
        val mine = ++round
        finishNow = false
        job = scope.launch {
            // The end of the voice's own sound must not be taken for the user's.
            delay(EAR_DELAY_MS)
            if (round != mine) return@launch
            if (runCatching { recorder.start() }.isFailure) {
                phase = HandsFreePhase.Waiting
                return@launch
            }
            phase = HandsFreePhase.Listening
            val end = SpeechEnd()
            var verdict = Heard.Going
            while (verdict == Heard.Going && !finishNow) {
                delay(POLL_MS)
                verdict = end.feed(recorder.level(), SystemClock.elapsedRealtime())
            }
            if (verdict == Heard.Nothing) {
                recorder.stopQuietly()
                phase = HandsFreePhase.Waiting
                return@launch
            }
            phase = HandsFreePhase.Sending
            val audio = recorder.stop()
            val heard = try {
                audio?.let { transcribe(it, "ogg") }?.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (round != mine) return@launch
            phase = HandsFreePhase.Waiting
            // Nothing made out (noise): wait for a tap rather than listen to the room again.
            if (!heard.isNullOrBlank()) send(heard)
        }
    }

    private companion object {
        const val POLL_MS = 150L
        const val EAR_DELAY_MS = 300L
    }
}
