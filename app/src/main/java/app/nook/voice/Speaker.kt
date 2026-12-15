package app.nook.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

enum class Voice(val label: String, val group: Group, val id: String) {
    BRITISH_1("1", Group.BRITISH, "en-gb-x-gba-network"), BRITISH_2("2", Group.BRITISH, "en-gb-x-gbc-network"), BRITISH_3("3", Group.BRITISH, "en-gb-x-gbg-network"),
    BRITISH_4("4", Group.BRITISH, "en-gb-x-gbb-network"), BRITISH_5("5", Group.BRITISH, "en-gb-x-gbd-network"), BRITISH_6("6", Group.BRITISH, "en-gb-x-rjs-network"),
    AMERICAN_1("1", Group.AMERICAN, "en-us-x-sfg-network"), AMERICAN_2("2", Group.AMERICAN, "en-us-x-tpf-network"), AMERICAN_3("3", Group.AMERICAN, "en-us-x-iob-network"),
    AMERICAN_4("4", Group.AMERICAN, "en-us-x-iog-network"), AMERICAN_5("5", Group.AMERICAN, "en-us-x-tpc-network"), AMERICAN_6("6", Group.AMERICAN, "en-us-x-iol-network"),
    AMERICAN_7("7", Group.AMERICAN, "en-us-x-iom-network"), AMERICAN_8("8", Group.AMERICAN, "en-us-x-tpd-network"),
    JENNY("Jenny", Group.DEVICE, "jenny"), ALBA("Alba", Group.DEVICE, "alba"), NORTHERN("Northern", Group.DEVICE, "northern");

    /** The first two are Google's, with the women first. */
    enum class Group(val title: String) { BRITISH("British, from Google"), AMERICAN("American, from Google"), DEVICE("On this device") }

    companion object {
        /** The best there is, if none has been chosen or it's gone. */
        fun choose(id: String, google: Boolean) = entries.firstOrNull { it.id == id && (google || it.group == Group.DEVICE) } ?: if (google) BRITISH_1 else JENNY
    }
}

/** Speaks replies, turning music down meanwhile. If Google's voices can't be reached, one on the device steps in. Main thread only. */
class Speaker(private val context: Context, private val voice: () -> Voice) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "nook-voice") }
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()

    private val google = GoogleVoice(context, attributes)

    /** Goes up every time we start or stop, so work for an older reply knows to give up. */
    private val turn = AtomicInteger()

    // Only touched on the worker thread.
    private var engine: OfflineTts? = null
    private var loaded: Voice? = null

    /** Loads the voice ahead of time so the first reply isn't slow. */
    fun prepare() {
        if (voice().group != Voice.Group.DEVICE) { google.prepare(); rest.run(); return }
        val wanted = spare()
        worker.execute { runCatching { engineFor(wanted) }.onFailure { Log.e("Nook", "Voice failed to load", it) } }
    }

    /** With one of Google's voices chosen, the one on the device only takes up memory while it's standing in. */
    private val rest = Runnable { if (voice().group != Voice.Group.DEVICE) worker.execute { engine?.release(); engine = null } }

    /** The one on the device to use, or to fall back on. */
    private fun spare() = voice().takeIf { it.group == Voice.Group.DEVICE } ?: Voice.JENNY

    /** [done] runs on the main thread once playback ends, unless [stop] or another [speak] comes first. */
    fun speak(text: String, done: () -> Unit) {
        stop()
        val mine = turn.get()
        audio.requestAudioFocus(focus)
        fun finished() {
            if (turn.get() != mine) return
            audio.abandonAudioFocusRequest(focus)
            done()
        }
        val wanted = voice()
        if (wanted.group == Voice.Group.DEVICE) onDevice(text, mine, ::finished)
        else google.speak(text, wanted.id, ::finished) { onDevice(text, mine, ::finished) }
    }

    private fun onDevice(text: String, mine: Int, finished: () -> Unit) {
        val wanted = spare()
        worker.execute {
            try {
                play(engineFor(wanted), text) { turn.get() == mine }
            } catch (e: Exception) {
                // The reply is still on screen, so carry on as if it had been said.
                Log.e("Nook", "Could not speak", e)
            }
            main.post(finished)
            main.removeCallbacks(rest)
            main.postDelayed(rest, REST_AFTER_MS)
        }
    }

    fun stop() {
        turn.incrementAndGet()
        google.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    /** Stops talking and turns music down while we listen. Undone by [stop]. */
    fun hush() {
        stop()
        audio.requestAudioFocus(focus)
    }

    private fun play(tts: OfflineTts, text: String, wanted: () -> Boolean) {
        if (!wanted()) return
        val rate = tts.sampleRate()
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, rate / 4 * Float.SIZE_BYTES)).build()
        try {
            track.play()
            var written = 0
            // Called once per sentence, so talking starts before the whole reply is ready. Must stay a full object:
            // the library looks this method up by its exact signature, and a lambda compiles to a different one.
            val onSentence = object : (FloatArray) -> Int {
                override fun invoke(samples: FloatArray): Int {
                    var at = 0
                    while (at < samples.size && wanted()) {
                        val n = track.write(samples, at, minOf(rate / 10, samples.size - at), AudioTrack.WRITE_BLOCKING)
                        if (n <= 0) break
                        at += n
                    }
                    written += at
                    return if (wanted()) 1 else 0
                }
            }
            tts.generateWithCallback(text, 0, 1f, onSentence)
            track.stop() // Plays out what's buffered.
            val giveUp = System.nanoTime() + 3_000_000_000L
            while (wanted() && track.playbackHeadPosition < written && System.nanoTime() < giveUp) Thread.sleep(20)
            if (!wanted()) { track.pause(); track.flush() }
        } finally {
            track.release()
        }
    }

    private fun engineFor(wanted: Voice): OfflineTts {
        engine?.let { if (loaded == wanted) return it }
        engine?.release()
        engine = null
        val made = OfflineTts(
            context.assets,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = "voices/${wanted.id}.onnx", tokens = "voices/${wanted.id}.tokens.txt",
                        dataDir = unpack(context, "voices/espeak-ng-data", "espeak-ng-data").path,
                    ),
                    numThreads = 2,
                ),
                maxNumSentences = 1,
            ),
        )
        engine = made
        loaded = wanted
        return made
    }

    fun shutdown() {
        stop()
        main.removeCallbacks(rest)
        google.shutdown()
        worker.execute { engine?.release(); engine = null }
        worker.shutdown()
    }

    private companion object {
        /** Long enough to see out a conversation. */
        const val REST_AFTER_MS = 120_000L
    }
}
