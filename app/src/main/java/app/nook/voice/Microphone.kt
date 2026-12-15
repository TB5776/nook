package app.nook.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Reads the mic on its own thread and feeds a [SpeechPipeline] until [stop] is called. */
class Microphone(
    private val createPipeline: () -> SpeechPipeline,
    private val onFailure: (String) -> Unit,
) {
    private val running = AtomicBoolean(true)
    /** Seconds to listen for, 0 to stop listening, or null for nothing to do. */
    private val request = AtomicReference<Int?>(null)
    private val thread = Thread(::run, "nook-mic").apply { start() }

    fun listen(seconds: Int) = request.set(seconds)
    fun cancel() = request.set(0)

    fun stop() {
        running.set(false)
        thread.join(2_000)
    }

    @SuppressLint("MissingPermission") // NookService checks before creating one.
    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val rate = SpeechPipeline.SAMPLE_RATE
        var recorder: AudioRecord? = null
        var echo: AcousticEchoCanceler? = null
        try {
            val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0) { "16 kHz recording is not supported" }
            // Two seconds of slack so a slow decode doesn't drop audio.
            val mic = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, rate * 2 * 2),
            )
            recorder = mic
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "The microphone could not be opened" }
            if (AcousticEchoCanceler.isAvailable()) {
                echo = AcousticEchoCanceler.create(mic.audioSessionId)?.apply { enabled = true }
            }
            mic.startRecording()
            val chunk = ShortArray(rate / 10)
            createPipeline().use { pipeline ->
                while (running.get()) {
                    val n = mic.read(chunk, 0, chunk.size)
                    check(n >= 0) { "The microphone stopped (error $n)" }
                    request.getAndSet(null)?.let { if (it > 0) pipeline.listen(it) else pipeline.cancel() }
                    if (n > 0) pipeline.feed(chunk, n)
                }
            }
        } catch (e: Exception) {
            Log.e("Nook", "Microphone failed", e)
            if (running.get()) onFailure(e.message ?: "The microphone failed")
        } finally {
            echo?.release()
            recorder?.release()
        }
    }
}
