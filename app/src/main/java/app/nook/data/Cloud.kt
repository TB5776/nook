package app.nook.data

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import android.util.Log
import androidx.core.content.edit
import app.nook.NookApp
import app.nook.command.Command
import app.nook.command.CommandParser
import app.nook.command.MediaAction
import app.nook.music.MusicDirector
import app.nook.music.MusicRequest
import app.nook.command.RoomRouter
import app.nook.ui.faces.Faces
import app.nook.voice.NookService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Nook's link to its web app: an account, the other Nooks and their rooms, settings changed from a phone,
 * photos, and messages. Holds one connection open, so it works from anywhere. Main thread only.
 */
class Cloud(private val app: NookApp, private val scope: CoroutineScope) {
    data class Peer(val id: String, val name: String, val room: String)

    data class State(
        val server: String,
        val connected: Boolean = false,
        /** The account this Nook is in, or null. */
        val email: String? = null,
        /** Someone on the same Wi-Fi asked to add this Nook to their account. */
        val claimBy: String? = null,
        val rooms: List<String> = emptyList(),
        val peers: List<Peer> = emptyList(),
        /** File URIs of photos from the web app, for the photo face. */
        val photos: List<String> = emptyList(),
    )

    /** A message on the screen until it's tapped. */
    data class Note(val id: Int, val text: String, val from: String)

    private val store = app.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    /** Not secret: the server keys everything about this Nook by it. */
    val id: String = store.getString("id", null) ?: hex(16).also { store.edit { putString("id", it) } }
    private val secret: String = store.getString("secret", null) ?: hex(32).also { store.edit { putString("secret", it) } }

    private val photoDir = File(app.filesDir, "cloud-photos")
    private val state = MutableStateFlow(State(server(), email = store.getString("email", null), photos = savedPhotos()))
    val status = state.asStateFlow()
    private val noteList = MutableStateFlow<List<Note>>(emptyList())
    val notes = noteList.asStateFlow()
    private val wantedPhotos = MutableStateFlow<List<String>?>(null)

    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var lastHeard = 0L
    private val nextId = AtomicInteger(1)
    private val acks = mutableMapOf<Int, CompletableDeferred<Int>>()

    fun server(): String = store.getString("server", null)?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: DEFAULT_SERVER

    /** For testing against a server of your own. Empty goes back to the usual one. */
    fun setServer(url: String) {
        store.edit { putString("server", url.trim()) }
        state.update { it.copy(server = server()) }
        socket?.cancel()
    }

    fun start() {
        scope.launch { keepConnected() }
        scope.launch {
            // Report the device's own changes, a moment after the last one.
            app.settings.values.map { it.synced().toString() }.distinctUntilChanged().collectLatest {
                delay(800)
                sendSettings()
            }
        }
        scope.launch {
            wantedPhotos.collectLatest { ids -> if (ids != null) fetchPhotos(ids) }
        }
        scope.launch {
            // Tell the web app what's playing: when the song changes, or it's paused or played.
            app.player.now.map { p -> listOf(p?.track, p?.playing, p?.onAir, p?.duration).joinToString("|") }.distinctUntilChanged().collectLatest {
                if (app.player.now.value != null) musicNote = ""
                delay(400)
                sendPlaying()
            }
        }
    }

    // --- The connection ---

    private suspend fun keepConnected() {
        var wait = 2_000L
        while (true) {
            if (server().isEmpty()) {
                state.map { it.server }.first { it.isNotEmpty() }
                continue
            }
            val closed = CompletableDeferred<Unit>()
            val request = Request.Builder().url("${server()}/api/device/connect").headers(identity()).build()
            val ws = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    scope.launch { lastHeard = System.currentTimeMillis(); wait = 2_000L; state.update { it.copy(connected = true) } }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    scope.launch {
                        lastHeard = System.currentTimeMillis()
                        if (text != "pong" && socket === webSocket) handle(text)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit) }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (response?.code == 401) Log.w("Nook", "The web app doesn't know this Nook")
                    closed.complete(Unit)
                }
            })
            socket = ws
            val keepAlive = scope.launch {
                while (true) {
                    delay(30_000)
                    if (System.currentTimeMillis() - lastHeard > 75_000) { ws.cancel(); closed.complete(Unit); break }
                    ws.send("ping")
                }
            }
            closed.await()
            keepAlive.cancel()
            if (socket === ws) socket = null
            state.update { it.copy(connected = false) }
            acks.values.forEach { it.complete(-1) }
            acks.clear()
            delay(wait + Random.nextLong(1_000))
            wait = (wait * 2).coerceAtMost(5 * 60_000L)
        }
    }

    private fun identity() = okhttp3.Headers.Builder()
        .add("X-Nook-Device", id)
        .add("Authorization", "Bearer $secret")
        .add("X-Nook-Name", deviceName())
        .add("X-Nook-Model", listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() && it != "unknown" }.joinToString(" "))
        .build()

    /** "Galaxy S10+" where the phone has a name, otherwise its model. */
    private fun deviceName(): String =
        SystemSettings.Global.getString(app.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun send(message: JSONObject): Boolean = socket?.send(message.toString()) ?: false

    // --- Music, from the web app ---

    private val director by lazy { MusicDirector(app) }
    private val audio by lazy { app.getSystemService(AudioManager::class.java) }

    /** What Nook last said about a song asked for from the web, like "There's no music app on here". */
    @Volatile private var musicNote = ""

    private suspend fun music(m: JSONObject) {
        fun text(key: String) = m.optString(key).trim().take(200).takeIf { !m.isNull(key) && it.isNotEmpty() }
        val said = when (m.optString("action")) {
            "play" -> {
                val request = MusicRequest(title = text("title"), artist = text("artist"), album = text("album"))
                if (request.query.isBlank()) return
                director.play(request, text("app"))
            }
            // Anything else, understood the way it would be by voice: "some jazz", "Capital FM".
            "search" -> {
                val what = text("text") ?: return
                when (val c = CommandParser.parse("play $what" + (text("app")?.let { " on $it" } ?: ""), LocalDateTime.now())) {
                    is Command.PlayStation -> director.station(c.name)
                    is Command.PlayMusic -> director.play(c.request, c.app)
                    else -> director.play(MusicRequest(query = what), text("app"))
                }
            }
            "pause" -> app.player.control(MediaAction.PAUSE)
            "resume" -> app.player.control(MediaAction.PLAY)
            "next" -> app.player.control(MediaAction.NEXT)
            "previous" -> app.player.control(MediaAction.PREVIOUS)
            "volume" -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val level = m.optInt("level", -1).takeIf { it in 0..100 } ?: return
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * level + 50) / 100, 0)
                ""
            }
            else -> return
        }
        if (said.isNotEmpty()) musicNote = said
        delay(300)
        sendPlaying()
    }

    private fun sendPlaying() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        val p = app.player.now.value
        val now = when {
            p != null -> JSONObject()
                .put("title", p.title).put("artist", if (p.isRadio) p.onAir.orEmpty() else p.artist).put("album", p.album)
                .put("source", p.source).put("playing", p.playing || p.loading).put("radio", p.isRadio).put("live", p.live)
                .put("canSkip", p.canSkip).put("duration", p.duration).put("position", p.position())
                .put("volume", volume).put("note", musicNote)
            musicNote.isNotEmpty() -> JSONObject().put("note", musicNote).put("volume", volume)
            else -> JSONObject.NULL
        }
        send(JSONObject().put("type", "playing").put("now", now))
    }

    private fun handle(text: String) {
        val m = try { JSONObject(text) } catch (_: JSONException) { return }
        when (m.optString("type")) {
            "hello" -> {
                val email = m.optString("email").takeIf { !m.isNull("email") && it.isNotEmpty() }
                store.edit { putString("email", email) }
                state.update { it.copy(email = email, claimBy = if (email != null) null else it.claimBy) }
                if (email == null) {
                    state.update { it.copy(rooms = emptyList(), peers = emptyList()) }
                    wantedPhotos.value = emptyList()
                    return
                }
                rooms(m)
                val applied = m.optJSONObject("settings")?.let(::apply).orEmpty()
                sendSettings(applied)
                wantedPhotos.value = ids(m.optJSONArray("photos"))
                sendPlaying()
            }
            "claim" -> state.update { it.copy(claimBy = m.optString("email").ifEmpty { null }) }
            "settings" -> m.optJSONObject("values")?.let { sendSettings(apply(it)) }
            "rooms" -> rooms(m)
            "photos" -> wantedPhotos.value = ids(m.optJSONArray("photos"))
            "message" -> {
                val note = Note(nextId.getAndIncrement(), m.optString("text").take(500), m.optString("from"))
                if (note.text.isBlank()) return
                noteList.update { (it + note).takeLast(5) }
                NookService.current?.assistant?.wakeScreen()
                if (m.optBoolean("speak")) NookService.current?.assistant?.announce(spoken(note))
            }
            "command" -> {
                val heard = m.optString("text").take(500)
                if (heard.isNotBlank()) NookService.current?.assistant?.perform(heard)
            }
            "music" -> scope.launch(Dispatchers.Main) { music(m) }
            "sent" -> acks.remove(m.optInt("id"))?.complete(m.optInt("count"))
        }
    }

    private fun spoken(note: Note) = when {
        note.from.startsWith("the ") && note.from != "the web app" -> "From ${note.from}: ${note.text}"
        else -> note.text
    }

    private fun rooms(m: JSONObject) {
        val rooms = m.optJSONArray("rooms")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.filter { it.isNotBlank() } ?: return
        val peers = m.optJSONArray("devices")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Peer(it.optString("id"), it.optString("name"), it.optString("room")) }
        }.orEmpty()
        state.update { it.copy(rooms = rooms, peers = peers) }
    }

    private fun ids(a: JSONArray?) = a?.let { (0 until it.length()).map(it::optString) }.orEmpty().filter { it.matches(PHOTO_ID) }

    // --- Settings, kept in step with the web app ---

    /** Applies changes from the web app and returns which were taken. */
    private fun apply(values: JSONObject): List<String> {
        var applied = emptyList<String>()
        app.settings.change { p -> p.withSynced(values).also { applied = it.second }.first }
        val city = values.optString("city").trim()
        if (values.has("city")) {
            applied = applied + "city"
            if (city.isNotEmpty() && !city.equals(app.settings.values.value.city, ignoreCase = true)) scope.launch {
                // If the town can't be found, the old one stays, and the web app is told which.
                try { app.weather.setCity(city) } catch (_: IOException) { }
                sendSettings()
            }
        }
        return applied
    }

    private fun sendSettings(applied: List<String> = emptyList()) {
        if (state.value.email == null) return
        send(JSONObject().put("type", "settings").put("values", app.settings.values.value.synced()).put("applied", JSONArray(applied)))
    }

    // --- Photos from the web app, kept on the device so they show without the internet ---

    private fun savedPhotos(): List<String> =
        store.getString("photos", "")!!.split(',').filter { it.matches(PHOTO_ID) }.map { File(photoDir, "$it.jpg") }.filter { it.exists() }.map { Uri.fromFile(it).toString() }

    private suspend fun fetchPhotos(ids: List<String>) {
        withContext(Dispatchers.IO) {
            photoDir.mkdirs()
            photoDir.listFiles()?.forEach { if (it.nameWithoutExtension !in ids) it.delete() }
        }
        val have = mutableListOf<String>()
        for (photo in ids) {
            val file = File(photoDir, "$photo.jpg")
            if (!file.exists() && !download(photo, file)) continue
            have += photo
        }
        store.edit { putString("photos", have.joinToString(",")) }
        state.update { it.copy(photos = have.map { Uri.fromFile(File(photoDir, "$it.jpg")).toString() }) }
    }

    private suspend fun download(photo: String, file: File): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${server()}/api/device/photos/$photo").headers(identity()).build()
        try {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return@withContext false
                val part = File(file.path + ".part")
                val body = r.body ?: return@withContext false
                part.outputStream().use { out -> body.byteStream().copyTo(out) }
                part.renameTo(file)
            }
        } catch (e: IOException) {
            Log.w("Nook", "Couldn't fetch a photo", e)
            false
        }
    }

    // --- Signing in, on the Nook itself ---

    /** Returns null when signed in, or what went wrong. */
    suspend fun signIn(email: String, password: String): String? = post("/api/device/signin", JSONObject().put("email", email.trim()).put("password", password))

    suspend fun signOut(): String? = post("/api/device/signout", JSONObject()).also {
        if (it == null) state.update { s -> s.copy(email = null, rooms = emptyList(), peers = emptyList()) }
    }

    private suspend fun post(path: String, body: JSONObject): String? = withContext(Dispatchers.IO) {
        if (server().isEmpty()) return@withContext "There's no web app to sign in to yet."
        val request = Request.Builder().url(server() + path).headers(identity()).post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            client.newCall(request).execute().use { r ->
                if (r.isSuccessful) null
                else if (r.code == 401 && !state.value.connected) "Nook hasn't reached the web app yet. Check the Wi‑Fi and try again."
                else try { JSONObject(r.body?.string().orEmpty()).optString("error").ifEmpty { null } } catch (_: JSONException) { null } ?: "That didn't work. Try again."
            }
        } catch (_: IOException) {
            "Couldn't reach the web app. Check the Wi‑Fi and try again."
        }
    }

    /** The answer to "add this Nook to …'s account?". */
    fun answerClaim(allow: Boolean) {
        send(JSONObject().put("type", "claim-answer").put("allow", allow))
        state.update { it.copy(claimBy = null) }
    }

    fun dismiss(note: Note) = noteList.update { it - note }

    // --- Other rooms, by voice ---

    /**
     * "Announce dinner's ready in the kitchen", or a command for the Nook in another room. Returns what to say,
     * or null if [heard] isn't for another room.
     */
    suspend fun forOtherRooms(heard: String): String? {
        val s = state.value
        val route = RoomRouter.route(heard, s.rooms, app.settings.values.value.room) { text ->
            when (CommandParser.parse(text, LocalDateTime.now())) {
                null, is Command.Home, is Command.HomeStatus, is Command.HomeTemperature, is Command.ShowCamera -> false
                else -> true
            }
        } ?: return null
        if (s.email == null) {
            return if (route is RoomRouter.Route.Announce) "To announce things, sign this Nook in to the web app first. It's in Settings, under Web app." else null
        }
        val (to, kind, text, room) = when (route) {
            is RoomRouter.Route.Announce -> listOf(route.room?.let { "room:$it" } ?: "all", "announce", route.text, route.room)
            is RoomRouter.Route.Forward -> listOf("room:${route.room}", "command", route.text, route.room)
        }
        val id = nextId.getAndIncrement()
        val ack = CompletableDeferred<Int>()
        acks[id] = ack
        val sent = send(JSONObject().put("type", "send").put("id", id).put("to", to).put("kind", kind).put("text", text))
        val count = if (sent) withTimeoutOrNull(8_000) { ack.await() } else null
        acks.remove(id)
        val where = room?.let { "the $it" } ?: "your other Nooks"
        return when {
            count == null || count < 0 -> "I couldn't reach the web app, so it wasn't sent."
            count == 0 -> if (room == null) "None of your other Nooks are online." else "The Nook in $where isn't online."
            kind == "announce" -> "Announced."
            else -> "Sent to $where."
        }
    }

    companion object {
        /** Where Nook's web app lives. Set when it's first put online. */
        const val DEFAULT_SERVER = "https://nook.tb5776.workers.dev"
        private val PHOTO_ID = Regex("[0-9a-f]{24}")

        private fun hex(bytes: Int) = ByteArray(bytes).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    }
}

// --- Which settings the web app can see and change. Secrets such as the Gemini key never leave the device. ---

private fun Float.rounded() = Math.round(this * 100) / 100.0

internal fun Preferences.synced(): JSONObject = JSONObject()
    .put("room", room).put("city", city).put("theme", theme.name).put("face", face)
    .put("clockSize", clock.size.name).put("clockPlace", clock.place.name)
    .put("clockX", clock.x?.rounded() ?: JSONObject.NULL).put("clockY", clock.y?.rounded() ?: JSONObject.NULL)
    .put("clock24", clock.twentyFourHour).put("clockWeather", clock.showWeather).put("clockDate", clock.showDate)
    .put("uiScale", uiScale.rounded())
    .put("night", night.name).put("nightFrom", "%02d:%02d".format(nightFrom.hour, nightFrom.minute)).put("nightTo", "%02d:%02d".format(nightTo.hour, nightTo.minute))
    .put("nightBrightness", nightBrightness.rounded())
    .put("doorbell", doorbell.name).put("snoozeMinutes", snoozeMinutes).put("sunriseMinutes", sunriseMinutes)
    .put("followUpSeconds", followUpSeconds).put("autoUpdate", autoUpdate)

/** Takes the changes that make sense and returns them, with the names of those taken. The town is looked up separately. */
internal fun Preferences.withSynced(v: JSONObject): Pair<Preferences, List<String>> {
    var p = this
    val taken = mutableListOf<String>()
    fun <T> take(key: String, read: (JSONObject) -> T?, set: (Preferences, T) -> Preferences) {
        if (!v.has(key)) return
        val value = try { read(v) } catch (_: Exception) { null } ?: return
        p = set(p, value)
        taken += key
    }
    fun text(key: String) = { o: JSONObject -> if (o.isNull(key)) null else o.optString(key) }
    fun <E : Enum<E>> choice(key: String, values: Array<E>) = { o: JSONObject -> values.firstOrNull { it.name == o.optString(key) } }
    fun number(key: String, range: ClosedFloatingPointRange<Double>) = { o: JSONObject -> o.optDouble(key).takeIf { !it.isNaN() && it in range } }
    fun whole(key: String, range: IntRange) = { o: JSONObject -> o.optDouble(key).takeIf { !it.isNaN() && it == Math.floor(it) && it.toInt() in range }?.toInt() }
    fun flag(key: String) = { o: JSONObject -> o.opt(key) as? Boolean }
    fun time(key: String) = { o: JSONObject -> o.optString(key).takeIf { it.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d")) }?.let(LocalTime::parse) }

    take("room", text("room")) { q, x -> q.copy(room = x.trim().take(40)) }
    take("theme", choice("theme", ThemeChoice.entries.toTypedArray())) { q, x -> q.copy(theme = x) }
    take("face", { o -> o.optString("face").takeIf { id -> Faces.all.any { it.id == id } } }) { q, x -> q.copy(face = x) }
    take("clockSize", choice("clockSize", ClockSize.entries.toTypedArray())) { q, x -> q.copy(clock = q.clock.copy(size = x)) }
    take("clockPlace", choice("clockPlace", ClockPlace.entries.toTypedArray())) { q, x -> q.copy(clock = q.clock.copy(place = x)) }
    // A dragged position: both or neither, as a null pair puts the clock back at its place.
    if (v.has("clockX") && v.has("clockY")) {
        val x = v.opt("clockX") as? Number
        val y = v.opt("clockY") as? Number
        if (x == null && y == null && v.isNull("clockX") && v.isNull("clockY")) { p = p.copy(clock = p.clock.copy(x = null, y = null)); taken += listOf("clockX", "clockY") }
        else if (x != null && y != null && x.toDouble() in 0.0..1.0 && y.toDouble() in 0.0..1.0) { p = p.copy(clock = p.clock.copy(x = x.toFloat(), y = y.toFloat())); taken += listOf("clockX", "clockY") }
    }
    take("clock24", flag("clock24")) { q, x -> q.copy(clock = q.clock.copy(twentyFourHour = x)) }
    take("clockWeather", flag("clockWeather")) { q, x -> q.copy(clock = q.clock.copy(showWeather = x)) }
    take("clockDate", flag("clockDate")) { q, x -> q.copy(clock = q.clock.copy(showDate = x)) }
    take("uiScale", number("uiScale", 0.7..1.4)) { q, x -> q.copy(uiScale = x.toFloat()) }
    take("night", choice("night", NightWhen.entries.toTypedArray())) { q, x -> q.copy(night = x) }
    take("nightFrom", time("nightFrom")) { q, x -> q.copy(nightFrom = x) }
    take("nightTo", time("nightTo")) { q, x -> q.copy(nightTo = x) }
    take("nightBrightness", number("nightBrightness", 0.0..1.0)) { q, x -> q.copy(nightBrightness = x.toFloat()) }
    take("doorbell", choice("doorbell", Doorbell.entries.toTypedArray())) { q, x -> q.copy(doorbell = x) }
    take("snoozeMinutes", whole("snoozeMinutes", 1..30)) { q, x -> q.copy(snoozeMinutes = x) }
    take("sunriseMinutes", whole("sunriseMinutes", 0..60)) { q, x -> q.copy(sunriseMinutes = x) }
    take("followUpSeconds", whole("followUpSeconds", 0..15)) { q, x -> q.copy(followUpSeconds = x) }
    take("autoUpdate", flag("autoUpdate")) { q, x -> q.copy(autoUpdate = x) }
    return p to taken
}
