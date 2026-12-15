package app.nook.music

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings as SystemSettings
import app.nook.MainActivity
import app.nook.NookApp
import app.nook.Show
import app.nook.data.Apps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Carries out requests for music and radio. Each returns what to say, or "" when the music speaks for itself. */
class MusicDirector(private val app: NookApp) {
    private val cover = Cover(app)
    private var starting: Job? = null

    suspend fun play(request: MusicRequest, appName: String?): String {
        val installed = withContext(Dispatchers.Default) { MusicApps.installed(app) }
        val chosen = if (appName != null) {
            Apps.match(appName, installed.map { it.label })?.let(installed::get) ?: return "I can't play music from $appName on this device."
        } else MusicApps.default(installed, app.settings.values.value.musicApp)
            ?: return "There's no music app on here to play that. I can play the radio, though."

        if (app.player.playQuietly(chosen.packageName, request)) return started()
        // Android silently ignores launches from the background unless this permission is held.
        val wasHome = app.homeVisible.value
        if (!wasHome && !SystemSettings.canDrawOverlays(app)) return "To play music while another app is on screen, allow Nook to display over other apps in settings."
        app.player.radio.stop()
        starting?.cancel()
        val press = PlayPresser.needed(chosen.packageName)
        val comeBack = wasHome && MusicListener.allowed(app) && SystemSettings.canDrawOverlays(app)
        if (press && PlayPresser.ready && comeBack) {
            cover.show(listOfNotNull(request.title, request.artist).ifEmpty { listOf(request.query) }
                .joinToString(" by ") { name -> name.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) } })
            delay(COVER_MS) // Let it be drawn before anything changes behind it.
        }
        val mark = app.player.mark(chosen.packageName)
        app.opened = chosen.packageName
        try { app.startActivity(MusicApps.intent(chosen.packageName, request)) }
        catch (_: ActivityNotFoundException) { cover.hide(); return "${chosen.label} wouldn't open." }
        catch (_: SecurityException) { cover.hide(); return "${chosen.label} wouldn't open." }
        // Come back once it's going. If it never starts, it probably wants something, like signing in, so leave it up.
        if (press && !PlayPresser.ready) return "Here's what I found. To let me start it for you, switch on press play in settings, under Music."
        starting = app.scope.launch {
            try {
                if (press && !PlayPresser.press(request.query)) return@launch
                if (!comeBack || !app.player.startedSince(mark)) return@launch
                show()
                withTimeoutOrNull(3_000) { app.homeVisible.first { it } }
                delay(COVER_MS)
            } finally { cover.hide() }
        }
        return ""
    }

    suspend fun setDefault(name: String): String {
        val installed = withContext(Dispatchers.Default) { MusicApps.installed(app) }
        if (installed.isEmpty()) return "There's no music app on here yet. Install one first."
        val chosen = Apps.match(name, installed.map { it.label })?.let(installed::get)
            ?: return "I can't find a music app called $name. You have ${installed.joinToString(", ") { it.label }}."
        app.settings.change { it.copy(musicApp = chosen.packageName) }
        return "Okay, I'll play music with ${chosen.label} from now on."
    }

    suspend fun station(name: String?): String {
        if (name == null) {
            val last = app.settings.values.value.lastStation ?: return nearby()
            return tune(listOf(last), last.name)
        }
        val found = try { Stations.search(name, country(), app.settings.values.value.city) } catch (_: IOException) { return OFFLINE }
        if (found.isEmpty()) return "I can't find a station called $name."
        return tune(found.take(3), name)
    }

    /** Some entries in the directory are out of date, so fall back on the next best. */
    private suspend fun tune(choices: List<Station>, name: String): String {
        for (station in choices) if (tune(station)) return started()
        return "I found $name, but it isn't streaming right now."
    }

    suspend fun tune(station: Station): Boolean {
        // Many stations are listed with an old plain address, but also answer on the secure one.
        val secure = station.copy(url = station.url.replaceFirst("http://", "https://"))
        val worked = listOf(station, secure).distinct().firstOrNull { app.player.radio.play(it) } ?: return false
        app.settings.change { it.copy(lastStation = worked) }
        return true
    }

    suspend fun nearby(): String {
        val p = app.settings.values.value
        if (p.latitude == null) return "I don't know where you are. Swipe down and set your town in settings."
        return try {
            val found = Stations.near(p.latitude, p.longitude, country())
            if (found.isEmpty()) return "I can't find any stations near you."
            app.stations.value = found
            show(Show.STATIONS)
            "Here are some stations near you. Say, play the first one, or tap one."
        } catch (_: IOException) { OFFLINE }
    }

    suspend fun pick(number: Int): String {
        val list = app.stations.value
        if (list.isEmpty()) return "There's no list to choose from. Try saying, show me stations near me."
        val station = list.getOrNull(number - 1) ?: return "There are only ${list.size} stations on the list."
        return tune(listOf(station), station.name)
    }

    /** Shows the player, unless that would pull them out of another app. */
    private fun started(): String {
        if (app.homeVisible.value) show()
        return ""
    }

    /** Brings Nook forward if it can, and shows [what] on it. */
    fun show(what: Show = Show.PLAYER): String {
        if (app.homeVisible.value) app.show.tryEmit(what) else open(what)
        return ""
    }

    /** Brings Nook in front of whatever else is open. */
    fun open(what: Show? = null) {
        if (SystemSettings.canDrawOverlays(app)) app.startActivity(
            Intent(app, MainActivity::class.java).putExtra(MainActivity.SHOW, what?.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }

    private fun country() = app.settings.values.value.country.ifEmpty { "GB" }

    private companion object {
        const val OFFLINE = "I can't reach the radio directory right now."
        const val COVER_MS = 300L
    }
}
