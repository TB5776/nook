package app.nook.voice

import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.Closeable
import kotlin.math.abs

/**
 * Wake word and speech-to-text over one continuous 16 kHz mono stream.
 *
 * While idle, a recogniser restricted to a handful of words listens for "hey nook". On a hit, the audio from
 * the end of "nook" onwards goes to [Dictation] until the speaker stops. That lets people
 * say "Hey Nook, set a timer" in one breath without losing the start of the command.
 *
 * Takes plain samples and knows nothing about the microphone, so tests can feed it recordings.
 * Not thread-safe: call everything from the audio thread.
 */
class SpeechPipeline(private val model: Model, private val dictation: Dictation, private val listener: Listener) : Closeable {
    interface Listener {
        /** [byName] is false when listening was started by [listen] and not by the wake word. */
        fun onWake(byName: Boolean)
        fun onPartial(text: String)
        /** [text] is empty if nobody said anything after the wake word. */
        fun onCommand(text: String)
    }

    private var wake = newWakeRecognizer()
    private var command: Dictation.Utterance? = null
    private var silenceLimit = 0L

    /** The last [HISTORY] samples, so speech that arrived before the wake word was confirmed isn't lost. */
    private val history = ShortArray(HISTORY)
    /** Samples fed to the current recogniser. */
    private var fed = 0L
    private var lastPartial = ""

    fun feed(samples: ShortArray, count: Int) {
        val active = command
        if (active == null) feedWake(samples, count) else feedCommand(active, samples, count)
    }

    /** Start listening without the wake word: the screen was tapped, or the conversation is carrying on. */
    fun listen(seconds: Int) = beginCommand(tail = 0, byName = false, seconds)

    /** Forget the sentence in progress and go back to waiting for the wake word. */
    fun cancel() {
        if (command == null) return
        command?.close()
        command = null
        renewWake()
    }

    private fun feedWake(samples: ShortArray, count: Int) {
        remember(samples, count)
        fed += count
        val endpoint = wake.acceptWaveForm(samples, count)
        val json = JSONObject(if (endpoint) wake.result else wake.partialResult)
        if (diagnose) logWake(samples, count, json)
        val end = wakePhraseEnd(json)
        if (end != null) {
            val since = fed - (end * SAMPLE_RATE).toLong()
            beginCommand(since.coerceIn(0, minOf(fed, HISTORY.toLong())).toInt(), byName = true, DEFAULT_WAIT_SECONDS)
        } else if (endpoint && fed > RENEW_AFTER) {
            // Vosk tracks word times as 32-bit floats, which drift on an endless stream.
            renewWake()
        }
    }

    /** Off unless you run: adb shell setprop log.tag.NookWake DEBUG, then restart Nook. */
    private val diagnose = Log.isLoggable("NookWake", Log.DEBUG)
    private var loudest = 0
    private var chunks = 0
    private var lastWords = ""

    private fun logWake(samples: ShortArray, count: Int, json: JSONObject) {
        for (i in 0 until count) loudest = maxOf(loudest, abs(samples[i].toInt()))
        if (++chunks % 20 == 0) { Log.d("NookWake", "peak level $loudest of 32767"); loudest = 0 }
        val words = json.optJSONArray("partial_result") ?: json.optJSONArray("result") ?: return
        val text = (0 until words.length()).map { words.getJSONObject(it) }
            .joinToString(" ") { "%s(%.2f)".format(it.getString("word"), it.optDouble("conf")) }
        if (text != lastWords) { lastWords = text; Log.d("NookWake", "heard $text") }
    }

    /** When "hey nook" finished, in seconds since the recogniser was created. */
    private fun wakePhraseEnd(json: JSONObject): Double? {
        val words = json.optJSONArray("partial_result") ?: json.optJSONArray("result") ?: return null
        for (i in 1 until words.length()) {
            val hey = words.getJSONObject(i - 1)
            val nook = words.getJSONObject(i)
            if (hey.getString("word") == "hey" && nook.getString("word") == "nook" &&
                hey.optDouble("conf", 1.0) >= MIN_CONFIDENCE && nook.optDouble("conf", 1.0) >= MIN_CONFIDENCE &&
                nook.getDouble("start") - hey.getDouble("end") < MAX_GAP_SECONDS
            ) return nook.getDouble("end")
        }
        return null
    }

    private fun beginCommand(tail: Int, byName: Boolean, seconds: Int) {
        command?.close()
        val utterance = dictation.Utterance()
        command = utterance
        silenceLimit = seconds * SAMPLE_RATE.toLong()
        fed = 0
        lastPartial = ""
        listener.onWake(byName)
        if (tail > 0) feedCommand(utterance, history.copyOfRange(HISTORY - tail, HISTORY), tail)
    }

    private fun feedCommand(utterance: Dictation.Utterance, samples: ShortArray, count: Int) {
        fed += count
        val finished = utterance.accept(samples, count)
        val partial = clean(utterance.text)
        if (partial.isNotEmpty() && partial != lastPartial) {
            lastPartial = partial
            listener.onPartial(partial)
        }
        val limit = if (lastPartial.isEmpty()) silenceLimit else COMMAND_LIMIT
        if (finished || fed > limit) {
            val text = clean(utterance.finish())
            cancel()
            listener.onCommand(text)
        }
    }

    private fun renewWake() {
        wake.close()
        wake = newWakeRecognizer()
        fed = 0
    }

    private fun newWakeRecognizer() = Recognizer(model, SAMPLE_RATE.toFloat(), WAKE_GRAMMAR).apply {
        setWords(true)
        setPartialWords(true)
    }

    private fun remember(samples: ShortArray, count: Int) {
        val n = minOf(count, HISTORY)
        System.arraycopy(history, n, history, 0, HISTORY - n)
        System.arraycopy(samples, count - n, history, HISTORY - n, n)
    }

    override fun close() {
        wake.close()
        command?.close()
        command = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val HISTORY = SAMPLE_RATE * 3 / 2
        private const val RENEW_AFTER = SAMPLE_RATE * 600L
        const val DEFAULT_WAIT_SECONDS = 6
        private const val COMMAND_LIMIT = SAMPLE_RATE * 20L
        private const val MIN_CONFIDENCE = 0.75
        private const val MAX_GAP_SECONDS = 0.4

        /** Sound-alikes give the recogniser somewhere else to put near misses, which cuts false wakes.
         * The model only knows these words, so after adding one run scripts/fetch-models.sh again. */
        private const val WAKE_GRAMMAR =
            """["hey nook", "hey", "nook", "hey look", "hey book", "hey luke", "hey nick", "look", "book", "hook", "took", "cook", "nuke", "new", "knew", "[unk]"]"""

        /** What the model makes of coughs and room noise. */
        private val noise = setOf("the", "huh", "a", "uh", "um", "hm", "hmm", "mm", "mhm", "ah", "oh")
        private val ownName = Regex("^(?:hey )?noo?k[,.!?]* *", RegexOption.IGNORE_CASE)

        internal fun clean(text: String): String {
            val t = text.trim().replace(ownName, "").trim()
            return if (t.lowercase().trimEnd('.', ',', '!', '?') in noise) "" else t
        }
    }
}
