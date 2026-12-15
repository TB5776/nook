package app.nook

import app.nook.home.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class NestTest {
    private val bell = "enterprises/p/devices/bell"
    private val list = """{"devices":[
        {"name":"$bell","type":"sdm.devices.types.DOORBELL","traits":{"sdm.devices.traits.Info":{"customName":""},"sdm.devices.traits.CameraLiveStream":{"supportedProtocols":["WEB_RTC"]},"sdm.devices.traits.DoorbellChime":{}},"parentRelations":[{"displayName":"Front door"}]},
        {"name":"enterprises/p/devices/cam","type":"sdm.devices.types.CAMERA","traits":{"sdm.devices.traits.Info":{"customName":"Garden"},"sdm.devices.traits.CameraLiveStream":{}},"parentRelations":[{"displayName":"Outside"}]},
        {"name":"enterprises/p/devices/heat","type":"sdm.devices.types.THERMOSTAT","traits":{"sdm.devices.traits.Info":{"customName":"Hall"}}}]}"""

    private fun press(at: Instant, what: String = "sdm.devices.events.DoorbellChime.Chime") = Base64.getEncoder().encodeToString(
        """{"eventId":"1","timestamp":"$at","resourceUpdate":{"name":"$bell","events":{"$what":{"eventId":"2"}}}}""".toByteArray())

    @Test fun findsCamerasAndDoorbells() {
        val found = Nest.read(JSONObject(list))
        assertEquals(listOf("Front door doorbell" to Kind.DOORBELL, "Garden" to Kind.CAMERA), found.map { it.name to it.kind })
        assertEquals(emptyList<Device>(), Nest.read(JSONObject("{}")))
    }

    @Test fun hearsOnlyFreshPresses() {
        val now = Instant.parse("2026-12-13T15:00:00Z")
        assertEquals(Nest.Press(bell, now.minusSeconds(5)), Nest.rang(press(now.minusSeconds(5)), now))
        assertNull(Nest.rang(press(now.minusSeconds(300)), now))
        assertNull(Nest.rang(press(now, "sdm.devices.events.CameraMotion.Motion"), now))
        assertNull(Nest.rang("not base64!", now))
    }

    @Test fun addsCamerasToTheHome() {
        val cameras = Nest.read(JSONObject(list))
        val lamp = Device("1", "Lamp", "Hall", Kind.LIGHT)
        assertEquals(HomeLink.State.Ready(listOf(lamp) + cameras), WithNest.join(HomeLink.State.Ready(listOf(lamp)), cameras))
        assertEquals(HomeLink.State.Ready(cameras), WithNest.join(HomeLink.State.SignedOut, cameras))
        assertEquals(HomeLink.State.SignedOut, WithNest.join(HomeLink.State.SignedOut, emptyList()))
    }

    @Test fun ignoresOtherVisitorsWhileSigningIn() {
        assertEquals("a/b", Nest.answer("GET /?state=x&code=a%2Fb HTTP/1.1")?.get("code"))
        assertNull(Nest.answer("GET /favicon.ico HTTP/1.1"))
        assertNull(Nest.answer(""))
    }

    @Test fun canStartSigningInAgain() = runBlocking {
        val account = MutableStateFlow(NestAccount("p", "42-abc", "secret"))
        val job = Job()
        val problems = CopyOnWriteArrayList<String>()
        val nest = Nest(CoroutineScope(Dispatchers.Default + job), { account.value }, account, { account.update(it) }, { what, _ -> problems += what }, opener = Dispatchers.Default)
        try {
            repeat(2) {
                val opened = CompletableDeferred<String>()
                nest.signIn({ opened.complete(it) }, {})
                assertTrue("state=" in withTimeout(5_000) { opened.await() })
            }
            assertEquals(emptyList<String>(), problems)
        } finally { job.cancel() }
    }

    /** The whole way through, against a stand-in for Google. */
    @Test fun listsWatchesAndHearsTheDoorbell() = runBlocking {
        val asked = CopyOnWriteArrayList<String>()
        val first = Instant.now()
        val presses = java.util.concurrent.ConcurrentLinkedQueue(listOf(first, first, first.plusSeconds(1)))
        val rung = CopyOnWriteArrayList<String>()
        val google = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { call ->
                val body = call.requestBody.readBytes().decodeToString()
                val path = call.requestURI.path
                asked += "${call.requestMethod} $path"
                val allowed = path == "/token" || call.requestHeaders.getFirst("Authorization") == "Bearer pass"
                val (code, answer) = when {
                    !allowed -> 401 to "{}"
                    path == "/token" -> 200 to """{"access_token":"pass","expires_in":3600}"""
                    path.endsWith("/devices") -> 200 to list
                    path.endsWith(":executeCommand") && "Generate" in body -> 200 to """{"results":{"answerSdp":"hello","mediaSessionId":"s","expiresAt":"${Instant.now().plusSeconds(300)}"}}"""
                    path.endsWith(":executeCommand") -> 200 to "{}"
                    path.endsWith("/topics") -> 200 to """{"topics":[{"name":"projects/42/topics/home-assistant-x"}]}"""
                    path.endsWith(":pull") -> presses.poll()?.let { 200 to """{"receivedMessages":[{"ackId":"a","message":{"data":"${press(it)}"}}]}""" } ?: run { Thread.sleep(300); 200 to "{}" }
                    // This device's feed is already there.
                    call.requestMethod == "PUT" -> 409 to """{"error":{"status":"ALREADY_EXISTS"}}"""
                    else -> 200 to "{}"
                }
                call.sendResponseHeaders(code, answer.toByteArray().size.toLong())
                call.responseBody.use { it.write(answer.toByteArray()) }
            }
            start()
        }
        val url = "http://127.0.0.1:${google.address.port}"
        val account = MutableStateFlow(NestAccount("p", "42-abc", "secret", "refresh", "nook-1"))
        val job = Job()
        val nest = Nest(CoroutineScope(Dispatchers.Default + job), { account.value }, account, { account.update(it) }, { _, _ -> }, Nest.Addresses(url, "$url/token", url, url))
        try {
            withTimeout(10_000) {
                assertEquals(2, nest.devices.first { it.isNotEmpty() }.size)
                val listening = launch(Dispatchers.Default) { nest.rings.collect { rung += it } }
                while (asked.count { it.endsWith(":pull") } < 5) delay(20)
                listening.cancel()
                assertEquals(listOf(bell, bell), rung)
                val live = nest.watch(bell, "offer")!!
                assertEquals("hello" to "s", live.answer to live.session)
                assertTrue(live.seconds in 290..300)
            }
            assertEquals(1, asked.count { it == "POST /token" })
            assertTrue("PUT /projects/42/subscriptions/nook-1" in asked)
            account.update { it.copy(refresh = "") }
            withTimeout(5_000) { nest.devices.first { it.isEmpty() } }
        } finally { job.cancel(); google.stop(0) }
        Unit
    }
}
