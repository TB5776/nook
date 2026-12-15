package app.nook

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.nook.command.Command
import app.nook.command.CommandParser
import app.nook.voice.Dictation
import app.nook.voice.SpeechPipeline
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.Model
import org.vosk.android.StorageService
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Runs recorded speech through the real models. Make the clips first with scripts/make-test-audio.sh. */
@RunWith(AndroidJUnit4::class)
class SpeechPipelineTest {
    private class Heard : SpeechPipeline.Listener {
        var wakes = 0
        val commands = mutableListOf<String>()
        override fun onWake(byName: Boolean) { wakes++ }
        override fun onPartial(text: String) {}
        override fun onCommand(text: String) { commands += text }
    }

    private fun play(clip: String): Heard {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("$clip.wav").use { it.readBytes() }
        val data = String(bytes, Charsets.ISO_8859_1).indexOf("data") + 8
        val pcm = ByteBuffer.wrap(bytes, data, bytes.size - data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val speech = ShortArray(pcm.remaining()).also { pcm.get(it) }
        val second = SpeechPipeline.SAMPLE_RATE
        val audio = ShortArray(second) + speech + ShortArray(second * 3)
        val heard = Heard()
        SpeechPipeline(model, dictation, heard).use { p ->
            for (chunk in audio.toList().chunked(second / 10)) p.feed(chunk.toShortArray(), chunk.size)
        }
        println("$clip -> wakes=${heard.wakes} commands=${heard.commands}")
        android.util.Log.i("NookTest", "$clip -> wakes=${heard.wakes} commands=${heard.commands}")
        return heard
    }

    @Test fun hearsCommandInOneBreath() = voices.forEach { voice ->
        val heard = play("wake_timer_$voice")
        assertEquals(voice, 1, heard.wakes)
        assertEquals(voice, Command.SetTimer(Duration.ofMinutes(5), null), CommandParser.parse(heard.commands.single(), LocalDateTime.now()))
    }

    @Test fun waitsForCommandAfterPause() = voices.forEach { voice ->
        val heard = play("wake_pause_$voice")
        assertEquals(voice, 1, heard.wakes)
        assertEquals(voice, Command.TellTime, CommandParser.parse(heard.commands.single(), LocalDateTime.now()))
    }

    @Test fun ignoresSoundAlikes() = voices.forEach { assertEquals(it, 0, play("nowake_$it").wakes) }

    companion object {
        private val voices = listOf("Daniel", "Samantha", "Moira")
        private lateinit var model: Model
        private lateinit var dictation: Dictation

        @BeforeClass @JvmStatic fun load() {
            val loaded = CompletableFuture<Model>()
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            StorageService.unpack(context, "model-en-gb", "model-test", { loaded.complete(it) }, { loaded.completeExceptionally(it) })
            model = loaded.get(60, TimeUnit.SECONDS)
            dictation = Dictation(context)
        }
    }
}
