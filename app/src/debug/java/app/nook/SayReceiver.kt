package app.nook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.nook.data.ThemeChoice
import app.nook.music.NowPlaying
import app.nook.voice.NookService
import kotlinx.coroutines.launch

/**
 * Debug builds only: pretend Nook heard something.
 * adb shell "am broadcast -n app.nook/.SayReceiver --es text 'set a timer for five minutes'"
 * --es cloud <url> points it at a web app of your own (e.g. http://10.0.2.2:8787 from an emulator).
 * --es face <id>, --es theme LIGHT|DARK|AUTO and --ef size 0.7-1.4 change the clock face, theme and size.
 * --es song "Title|Artist|seconds in|length" pretends that's playing (no sound), to try the player and lyrics.
 * --ez update true checks for an update now and logs each step, like "Downloading version 1.0… 42%".
 * With --ez demo true instead, it connects to a [DemoHome], and then --ez ring true presses its doorbell.
 */
class SayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as NookApp
        if (intent.hasExtra("face")) { app.settings.change { it.copy(face = intent.getStringExtra("face").orEmpty()) }; return }
        if (intent.hasExtra("cloud")) { app.cloud.setServer(intent.getStringExtra("cloud").orEmpty()); return }
        if (intent.hasExtra("size")) { app.settings.change { it.copy(uiScale = intent.getFloatExtra("size", 1f)) }; return }
        if (intent.hasExtra("theme")) { app.settings.change { it.copy(theme = ThemeChoice.valueOf(intent.getStringExtra("theme").orEmpty())) }; return }
        if (intent.hasExtra("updatesrc")) { app.settings.change { it.copy(updateSource = intent.getStringExtra("updatesrc").orEmpty()) }; return }
        if (intent.getBooleanExtra("update", false)) { app.scope.launch { Log.i("Nook", "manual update: ${app.updater.update(auto = false) { Log.i("Nook", "update step: $it") }}") }; return }
        intent.getStringExtra("song")?.let { song ->
            val (title, artist, into, length) = (song.split('|') + List(4) { "" }).take(4)
            app.player.pretend(NowPlaying(
                packageName = "app.nook.pretend", source = "Pretend", title = title, artist = artist, playing = true,
                duration = (length.toLongOrNull() ?: 240) * 1000, canSeek = true,
                positionThen = (into.toLongOrNull() ?: 0) * 1000, then = android.os.SystemClock.elapsedRealtime(),
            ))
            return
        }
        if (intent.getBooleanExtra("demo", false)) return app.home.use(DemoHome(app))
        if (intent.getBooleanExtra("ring", false)) { (app.home.source as? DemoHome)?.rings?.tryEmit("11"); return }
        val assistant = NookService.current?.assistant ?: return
        assistant.onWake(byName = true)
        val text = intent.getStringExtra("text").orEmpty()
        // --ez slow true: says it the way a person would, a word at a time after a pause, so the screen can be watched.
        if (!intent.getBooleanExtra("slow", false)) return assistant.onCommand(text)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val words = text.split(" ")
        words.indices.forEach { i -> main.postDelayed({ assistant.onPartial(words.take(i + 1).joinToString(" ")) }, 1_200L + i * 280L) }
        main.postDelayed({ assistant.onCommand(text) }, 1_200L + words.size * 280L + 400L)
    }
}
