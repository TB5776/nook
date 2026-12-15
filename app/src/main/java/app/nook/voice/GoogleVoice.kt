package app.nook.voice

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log

/**
 * Google's own voices, through the speech engine that comes with its apps. They're made on Google's servers as they're
 * needed, which is why they sound better than anything that runs on the device. Main thread only.
 */
class GoogleVoice(private val context: Context, private val attributes: AudioAttributes) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    /** Something to say, waiting for the engine to start. */
    private var whenReady: (() -> Unit)? = null
    private var current: Job? = null
    private var count = 0

    private class Job(val id: String, val done: () -> Unit, val failed: () -> Unit) { var begun = false }

    fun prepare() {
        if (engine != null || !installed(context)) return
        engine = TextToSpeech(context, { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) reset()
            whenReady?.invoke()
            whenReady = null
        }, ENGINE)
    }

    /** One of [done] or [failed] is called on the main thread, unless [stop] comes first. [failed] means nothing was said. */
    fun speak(text: String, voice: String, done: () -> Unit, failed: () -> Unit) {
        stop()
        prepare()
        if (engine == null || !online()) return failed()
        val job = Job("nook-${++count}", done, failed)
        current = job
        if (ready) begin(job, text, voice) else whenReady = { if (current === job) begin(job, text, voice) }
        // On a bad connection, better another voice soon than this one eventually.
        main.postDelayed({ if (current === job && !job.begun) end(job, worked = false) }, PATIENCE_MS)
    }

    private fun begin(job: Job, text: String, voice: String) {
        val tts = engine
        val chosen = tts?.voices?.firstOrNull { it.name == voice } ?: return end(job, worked = false)
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(listener)
        tts.voice = chosen
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), job.id) != TextToSpeech.SUCCESS) {
            reset()
            end(job, worked = false)
        }
    }

    fun stop() {
        if (current == null) return
        current = null
        engine?.stop()
    }

    fun shutdown() { current = null; reset() }

    private fun reset() {
        engine?.shutdown()
        engine = null
        ready = false
    }

    private fun end(job: Job, worked: Boolean) {
        if (current !== job) return
        current = null
        if (!worked) { engine?.stop(); Log.w("Nook", "Google's voice didn't answer") }
        // Stopping partway is better than starting again in a different voice.
        if (worked || job.begun) job.done() else job.failed()
    }

    private val listener = object : UtteranceProgressListener() {
        private fun about(id: String?, then: (Job) -> Unit) { main.post { current?.takeIf { it.id == id }?.let(then) } }
        override fun onStart(id: String?) = about(id) { it.begun = true }
        override fun onDone(id: String?) = about(id) { end(it, worked = true) }
        override fun onError(id: String?, code: Int) = about(id) { end(it, worked = false) }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) = about(id) { end(it, worked = false) }
    }

    private fun online() = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    companion object {
        private const val ENGINE = "com.google.android.tts"
        private const val PATIENCE_MS = 2_500L
        fun installed(context: Context) = try { context.packageManager.getApplicationInfo(ENGINE, 0).enabled } catch (_: PackageManager.NameNotFoundException) { false }
    }
}
