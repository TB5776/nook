package app.nook

import android.content.Context
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.nook.voice.Dictation
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** What each part of speech costs. Only reports, in logcat under NookTest. */
@RunWith(AndroidJUnit4::class)
class MemoryTest {
    private fun rss(key: String) = File("/proc/self/status").readLines().first { it.startsWith(key) }.filter(Char::isDigit).toInt() / 1024
    private fun <T> cost(what: String, make: () -> T): T {
        System.gc(); Thread.sleep(500)
        val before = rss("RssAnon"); val heap = Debug.getNativeHeapAllocatedSize(); val start = System.currentTimeMillis()
        var peak = 0; var going = true
        val watcher = Thread { while (going) { peak = maxOf(peak, rss("RssAnon")); Thread.sleep(2) } }.also { it.start() }
        val made = make()
        val took = System.currentTimeMillis() - start; going = false; watcher.join(); System.gc(); Thread.sleep(500)
        Log.i("NookTest", "$what: anon +${rss("RssAnon") - before} MB, heap +${(Debug.getNativeHeapAllocatedSize() - heap) / 1048576} MB, peak +${peak - before} MB, ${took} ms")
        return made
    }

    @Test fun costs() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val unpacked = CompletableFuture<Model>()
        StorageService.unpack(context, "model-en-gb", "model-test", { unpacked.complete(it) }, { unpacked.completeExceptionally(it) })
        unpacked.get(60, TimeUnit.SECONDS).close()
        val path = File(context.getExternalFilesDir(null), "model-test/model-en-gb").path
        val model = cost("wake model") { Model(path) }
        val wake = cost("wake recogniser") { Recognizer(model, 16000f, """["hey nook", "hey", "nook", "look", "[unk]"]""").also { it.acceptWaveForm(ShortArray(16000), 16000) } }
        val dictation = cost("dictation") { Dictation(context) }
        cost("one sentence") { dictation.Utterance().use { u -> repeat(50) { u.accept(ShortArray(1600), 1600) } } }
        wake.close(); dictation.close(); model.close()
    }
}
