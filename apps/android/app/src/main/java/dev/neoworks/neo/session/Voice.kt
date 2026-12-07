// Voice input: the phone records (Ogg/Opus, small and accepted by speech.transcribe), the desktop
// writes it out, the text lands in the composer to read over before sending.
package dev.neoworks.neo.session

import android.content.Context
import android.media.MediaRecorder
import android.util.Base64
import java.io.File

class Recorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null

    val recording: Boolean get() = recorder != null

    /** How loud it was since the last call, 0 to 32767 (0 when not recording). */
    fun level(): Int = runCatching { recorder?.maxAmplitude }.getOrNull() ?: 0

    fun start() {
        stopQuietly()
        val out = File.createTempFile("voice", ".ogg", context.cacheDir)
        val r = MediaRecorder(context)
        r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
        r.setAudioSamplingRate(16_000)
        r.setAudioEncodingBitRate(24_000)
        r.setOutputFile(out.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        file = out
    }

    /** The recording as base64 Ogg; null when nothing usable was recorded. */
    fun stop(): String? {
        val r = recorder ?: return null
        val out = file
        recorder = null
        file = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok || out == null) {
            out?.delete()
            return null
        }
        val bytes = out.readBytes()
        out.delete()
        return if (bytes.isEmpty()) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun stopQuietly() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
        file?.delete()
        file = null
    }
}
