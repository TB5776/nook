package app.nook.home

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** What it takes to reach somebody's cameras through Google's Device Access programme. */
data class NestAccount(
    val project: String = "", val client: String = "", val secret: String = "",
    /** From signing in. Good until it's withdrawn. */
    val refresh: String = "",
    /** This device's own feed of doorbell presses, so two Nooks both hear each one. */
    val feed: String = "",
) {
    val filledIn get() = project.isNotBlank() && client.isNotBlank() && secret.isNotBlank()
    val signedIn get() = filledIn && refresh.isNotBlank()
}

/**
 * Nest cameras and doorbells through Device Access, because Google Home won't share them with ordinary projects.
 * Live view only: Google doesn't let the other end hear us this way.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Nest(
    private val scope: CoroutineScope,
    private val account: () -> NestAccount,
    private val accounts: Flow<NestAccount>,
    private val save: ((NestAccount) -> NestAccount) -> Unit,
    private val log: (String, Exception?) -> Unit,
    private val at: Addresses = Addresses(),
    private val opener: CoroutineDispatcher = Dispatchers.Main,
) {
    class Addresses(
        val permission: String = "https://nestservices.google.com/partnerconnections",
        val token: String = "https://oauth2.googleapis.com/token",
        val devices: String = "https://smartdevicemanagement.googleapis.com/v1",
        val feed: String = "https://pubsub.googleapis.com/v1",
    )
    internal data class Press(val bell: String, val at: Instant)
    class Refused(val code: Int, val reason: String) : IOException("HTTP $code $reason")

    private val found = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = found
    private val said = MutableStateFlow<String?>(null)
    /** How signing in is going. Shown as it is. */
    val message: StateFlow<String?> = said

    /** The password of the moment, and when it stops working. */
    private var pass: Pair<String, Instant>? = null
    private val passing = Mutex()
    private var signing: Job? = null

    init {
        scope.launch {
            accounts.distinctUntilChangedBy { it.refresh }.collectLatest { a ->
                passing.withLock { pass = null }
                if (!a.signedIn) { found.value = emptyList(); return@collectLatest }
                var tries = 0
                while (true) {
                    val worked = look()
                    tries = if (worked) 0 else tries + 1
                    // Now and then, for cameras added or renamed.
                    delay(if (worked) Duration.ofHours(1).toMillis() else 10_000L shl tries.coerceAtMost(6))
                }
            }
        }
    }

    private suspend fun look(): Boolean = try {
        found.value = read(ask("GET", "${at.devices}/enterprises/${account().project}/devices"))
        log("Nest: ${found.value.size} cameras", null)
        said.value = if (found.value.isEmpty()) "You’re signed in, but Google isn’t sharing any cameras. Sign in again and turn them on." else null
        true
    } catch (e: IOException) {
        log("Can't list the Nest cameras", e)
        said.value = if (e is Refused) explain(e) else null
        false
    }

    // --- Signing in ---

    /** Sends them to Google in a browser, with [open]. It comes back to a page that only this device can see. */
    fun signIn(open: (String) -> Unit, done: () -> Unit) {
        val a = account()
        if (!a.filledIn) { said.value = "Fill in all three boxes first."; return }
        val before = signing
        signing = scope.launch {
            // The last try has to let go of the port first.
            before?.cancelAndJoin()
            said.value = "Waiting for you to finish in the browser."
            val check = UUID.randomUUID().toString()
            try {
                val code = withContext(Dispatchers.IO) {
                    ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                        withContext(opener) {
                            open("${at.permission}/${a.project}/auth?" + form("redirect_uri" to BACK, "access_type" to "offline", "prompt" to "consent",
                                "client_id" to a.client, "response_type" to "code", "state" to check, "scope" to "$SEE $HEAR"))
                        }
                        wait(server, check)
                    }
                } ?: run { said.value = "You didn’t finish signing in. Try again when you’re ready."; return@launch }
                val answer = fetch("POST", at.token, body = form("grant_type" to "authorization_code", "code" to code, "redirect_uri" to BACK,
                    "client_id" to a.client, "client_secret" to a.secret), type = FORM)
                val refresh = answer.optString("refresh_token")
                if (refresh.isEmpty()) { said.value = "Google didn’t finish signing you in. Try again."; return@launch }
                said.value = "Looking for your cameras."
                save { it.copy(refresh = refresh, feed = it.feed.ifEmpty { "nook-" + UUID.randomUUID().toString().take(8) }) }
                done()
            } catch (e: IOException) {
                log("Couldn't sign in to Nest", e)
                said.value = if (e is Refused) explain(e) else "Nook couldn’t reach Google. Check the connection and try again."
            }
        }
    }

    fun signOut() {
        signing?.cancel()
        save { it.copy(refresh = "") }
        said.value = null
    }

    /** Null if they gave up or said no. */
    private suspend fun wait(server: ServerSocket, check: String): String? = runInterruptible {
        val end = System.currentTimeMillis() + Duration.ofMinutes(10).toMillis()
        server.soTimeout = 1_000
        while (System.currentTimeMillis() < end) {
            if (Thread.interrupted()) throw InterruptedException()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            val line = try {
                socket.soTimeout = 3_000
                socket.getInputStream().bufferedReader().readLine().orEmpty().also {
                    val page = "<!doctype html><meta name=viewport content='width=device-width'><body style='font:24px sans-serif;margin:48px'>You can go back to Nook now."
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\nContent-Length: ${page.toByteArray().size}\r\n\r\n$page".toByteArray())
                }
            } catch (_: IOException) { continue } finally { runCatching { socket.close() } }
            val answer = answer(line) ?: continue
            // Anything else on the device could knock on this door.
            if (answer["state"] != check) continue
            return@runInterruptible answer["code"]
        }
        null
    }

    private fun explain(e: Refused) = when {
        e.reason == "invalid_client" || e.reason == "unauthorized_client" -> "Google doesn’t recognise that client ID and secret. Check them and try again."
        e.reason == "invalid_grant" -> "Google has ended this sign-in. Sign in again."
        e.code == 404 || e.code == 403 -> "Google won’t share your cameras with this project. Check the project ID, then sign in again."
        else -> "Google had a problem (${e.code}). Nook will keep trying."
    }

    // --- Watching ---

    private suspend fun tell(id: String, command: String, vararg with: Pair<String, String>): JSONObject? = try {
        ask("POST", "${at.devices}/$id:executeCommand", JSONObject().put("command", "sdm.devices.commands.CameraLiveStream.$command").put("params", JSONObject(with.toMap())))
            .optJSONObject("results") ?: JSONObject()
    } catch (e: IOException) { log("The camera refused $command", e); null }

    suspend fun watch(id: String, offer: String): HomeLink.Live? = tell(id, "GenerateWebRtcStream", "offerSdp" to offer)?.let {
        val answer = it.optString("answerSdp")
        if (answer.isEmpty()) null else HomeLink.Live(answer, it.optString("mediaSessionId"), left(it))
    }
    suspend fun watchLonger(id: String, session: String): Int? = tell(id, "ExtendWebRtcStream", "mediaSessionId" to session)?.let(::left)
    suspend fun stopWatching(id: String, session: String) { tell(id, "StopWebRtcStream", "mediaSessionId" to session) }

    private fun left(results: JSONObject): Int {
        val end = try { Instant.parse(results.optString("expiresAt")) } catch (_: DateTimeException) { null }
        // This device's clock could be off, and it's five minutes at most.
        return (end?.let { Duration.between(Instant.now(), it).seconds } ?: 240).coerceIn(40, 300).toInt()
    }

    // --- The doorbell ---

    val rings: Flow<String> = accounts.distinctUntilChangedBy { it.refresh to it.feed }.flatMapLatest { a ->
        if (!a.signedIn || a.feed.isEmpty()) emptyFlow() else flow {
            // A client ID starts with the number of the project it belongs to, and that's where the feed is.
            val home = "${at.feed}/projects/${a.client.substringBefore('-')}"
            val mine = "$home/subscriptions/${a.feed}"
            var ready = false
            val heard = mutableMapOf<String, Instant>()
            while (currentCoroutineContext().isActive) {
                try {
                    if (!ready) {
                        follow(home, mine)
                        ready = true
                        log("Nest: listening for the doorbell", null)
                        // Google only starts sending once the devices are asked for with the feed in place.
                        look()
                    }
                    val got = ask("POST", "$mine:pull", JSONObject().put("maxMessages", 10), patience = 100_000).optJSONArray("receivedMessages") ?: continue
                    val all = (0 until got.length()).map(got::getJSONObject)
                    all.forEach { log("Nest said: " + about(it.optJSONObject("message")?.optString("data").orEmpty()), null) }
                    all.mapNotNull { rang(it.optJSONObject("message")?.optString("data").orEmpty(), Instant.now()) }.forEach { press ->
                        // Google can report one press again, a good while later.
                        if (heard.put(press.bell, press.at) != press.at) emit(press.bell)
                    }
                    ask("POST", "$mine:acknowledge", JSONObject().put("ackIds", JSONArray(all.map { it.getString("ackId") })))
                } catch (_: SocketTimeoutException) {
                    // Nothing happened for a while.
                } catch (e: IOException) {
                    log("Can't hear the doorbell", e)
                    if (e is Refused && e.code == 404) ready = false
                    delay(60_000)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun follow(home: String, mine: String) {
        val topics = ask("GET", "$home/topics").optJSONArray("topics") ?: throw Refused(404, "no feed")
        val names = (0 until topics.length()).map { topics.getJSONObject(it).getString("name") }
        // There's normally only the one.
        val topic = names.firstOrNull { n -> listOf("nest", "sdm", "home", "nook").any { it in n.substringAfterLast('/') } } ?: names.first()
        try {
            ask("PUT", mine, JSONObject().put("topic", topic).put("ackDeadlineSeconds", 30).put("messageRetentionDuration", "600s"))
        } catch (e: Refused) { if (e.code != 409) throw e }
    }

    // --- Asking Google ---

    private suspend fun pass(): String = passing.withLock {
        pass?.takeIf { it.second > Instant.now() }?.let { return it.first }
        val a = account()
        val answer = fetch("POST", at.token, body = form("grant_type" to "refresh_token", "refresh_token" to a.refresh, "client_id" to a.client, "client_secret" to a.secret), type = FORM)
        val token = answer.optString("access_token").ifEmpty { throw IOException("No token") }
        pass = token to Instant.now().plusSeconds(answer.optLong("expires_in", 3600) - 120)
        token
    }

    private suspend fun ask(method: String, url: String, body: JSONObject? = null, patience: Int = 20_000): JSONObject =
        fetch(method, url, body?.toString(), "application/json", pass(), patience)

    private suspend fun fetch(method: String, url: String, body: String?, type: String, token: String? = null, patience: Int = 20_000): JSONObject = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = patience
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = connection.responseCode
            val text = (if (code < 400) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            val json = try { JSONObject(text.ifBlank { "{}" }) } catch (_: JSONException) { JSONObject() }
            if (code >= 400) throw Refused(code, json.optJSONObject("error")?.optString("status") ?: json.optString("error"))
            json
        } finally { connection.disconnect() }
    }

    companion object {
        private const val PORT = 8127
        /** Has to be listed on the OAuth client, exactly like this. */
        const val BACK = "http://localhost:$PORT"
        private const val SEE = "https://www.googleapis.com/auth/sdm.service"
        private const val HEAR = "https://www.googleapis.com/auth/pubsub"
        private const val FORM = "application/x-www-form-urlencoded"
        private const val PREFIX = "enterprises/"
        fun owns(id: String) = id.startsWith(PREFIX)

        private fun form(vararg fields: Pair<String, String>) = fields.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }

        /** What came back in the first line of a request, such as "GET /?state=…&code=… HTTP/1.1". Null if it's about something else. */
        internal fun answer(line: String): Map<String, String>? = try {
            URI(line.split(" ").getOrNull(1).orEmpty()).rawQuery?.split("&")?.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("=", ""), "UTF-8") }
        } catch (_: Exception) { null }

        internal fun read(answer: JSONObject): List<Device> {
            val all = answer.optJSONArray("devices") ?: return emptyList()
            return (0 until all.length()).map(all::getJSONObject).mapNotNull { d ->
                val traits = d.optJSONObject("traits") ?: return@mapNotNull null
                if (!traits.has("sdm.devices.traits.CameraLiveStream")) return@mapNotNull null
                val kind = if (traits.has("sdm.devices.traits.DoorbellChime")) Kind.DOORBELL else Kind.CAMERA
                val room = d.optJSONArray("parentRelations")?.optJSONObject(0)?.optString("displayName").orEmpty()
                val name = traits.optJSONObject("sdm.devices.traits.Info")?.optString("customName").orEmpty()
                Device(d.getString("name"), name.ifBlank { "$room ${if (kind == Kind.DOORBELL) "doorbell" else "camera"}".trim().replaceFirstChar { it.uppercase() } }, room, kind)
            }
        }

        /** What sort of thing happened and when, without saying where. */
        internal fun about(data: String): String = try {
            val event = JSONObject(Base64.getDecoder().decode(data).decodeToString())
            val update = event.optJSONObject("resourceUpdate")
            val what = listOf("events", "traits").flatMap { update?.optJSONObject(it)?.keys()?.asSequence()?.toList().orEmpty() }.joinToString { it.substringAfter("sdm.devices.") }
            "${what.ifEmpty { "something else" }} at ${event.optString("timestamp")}"
        } catch (_: JSONException) { "something unreadable" } catch (_: IllegalArgumentException) { "something unreadable" }

        /** The doorbell that was pressed, if that's what [data] is about and it was only just now. */
        internal fun rang(data: String, now: Instant): Press? = try {
            val event = JSONObject(Base64.getDecoder().decode(data).decodeToString())
            val about = event.getJSONObject("resourceUpdate")
            val at = Instant.parse(event.getString("timestamp"))
            val fresh = Duration.between(at, now).abs() < Duration.ofMinutes(1)
            Press(about.getString("name"), at).takeIf { fresh && about.optJSONObject("events")?.has("sdm.devices.events.DoorbellChime.Chime") == true }
        } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null } catch (_: DateTimeException) { null }
    }
}

/** [home] with the cameras from [nest] added. */
internal class WithNest(private val home: HomeLink, private val nest: Nest, scope: CoroutineScope) : HomeLink by home {
    override val state: StateFlow<HomeLink.State> = combine(home.state, nest.devices) { state, cameras -> join(state, cameras) }
        .let { flow -> MutableStateFlow(home.state.value).also { into -> scope.launch { flow.collect { into.value = it } } } }
    override val rings: Flow<String> = merge(home.rings, nest.rings)
    override fun talks(id: String) = !Nest.owns(id) && home.talks(id)
    override suspend fun watch(id: String, offer: String) = if (Nest.owns(id)) nest.watch(id, offer) else home.watch(id, offer)
    override suspend fun watchLonger(id: String, session: String) = if (Nest.owns(id)) nest.watchLonger(id, session) else home.watchLonger(id, session)
    override suspend fun stopWatching(id: String, session: String) = if (Nest.owns(id)) nest.stopWatching(id, session) else home.stopWatching(id, session)

    companion object {
        fun join(state: HomeLink.State, cameras: List<Device>) = when {
            cameras.isEmpty() || state is HomeLink.State.Starting -> state
            state is HomeLink.State.Ready -> HomeLink.State.Ready(state.devices.filter { !it.watchable } + cameras)
            else -> HomeLink.State.Ready(cameras)
        }
    }
}
