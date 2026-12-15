package app.nook.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable
import java.io.File

/** Full speech-to-text, for what's said after the wake word. Slow to create, so keep one for the life of the app. */
class Dictation(context: Context) : Closeable {
    // Read from real files, which takes a quarter of the memory of reading it straight from the APK.
    private val folder = unpack(context, "dictation", "dictation")
    private fun file(name: String) = File(folder, name).path

    private val recognizer = OnlineRecognizer(
        null,
        OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(file("encoder.onnx"), file("decoder.onnx"), file("joiner.onnx")),
                tokens = file("tokens.txt"),
                numThreads = 2,
            ),
            endpointConfig = EndpointConfig(
                // Saying nothing at all is timed by SpeechPipeline, because the limit is a setting.
                rule1 = EndpointRule(false, 60f, 0f),
                rule2 = EndpointRule(true, PAUSE_SECONDS, 0f),
                rule3 = EndpointRule(false, 0f, 60f),
            ),
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        ),
    )

    /** One spoken sentence. */
    inner class Utterance : Closeable {
        private val stream = recognizer.createStream()

        init {
            // The model mishears the first word if speech starts abruptly.
            stream.acceptWaveform(FloatArray(RATE / 2), RATE)
        }

        val text: String get() = recognizer.getResult(stream).text

        /** Returns true once the speaker has finished. */
        fun accept(samples: ShortArray, count: Int): Boolean {
            stream.acceptWaveform(FloatArray(count) { samples[it] / 32768f }, RATE)
            decode()
            return recognizer.isEndpoint(stream)
        }

        /** Pushes the last words out of the model's look-ahead. */
        fun finish(): String {
            stream.acceptWaveform(FloatArray(RATE / 2), RATE)
            stream.inputFinished()
            decode()
            return text
        }

        private fun decode() { while (recognizer.isReady(stream)) recognizer.decode(stream) }

        override fun close() = stream.release()
    }

    override fun close() = recognizer.release()

    private companion object {
        const val RATE = SpeechPipeline.SAMPLE_RATE
        /** Long enough to think mid-sentence, short enough not to feel slow. */
        const val PAUSE_SECONDS = 0.9f
    }
}
