package app.nook

import app.nook.brain.Context
import app.nook.brain.Gemini
import app.nook.brain.Handoff
import app.nook.command.*
import kotlinx.coroutines.runBlocking
import app.nook.music.MusicRequest
import org.json.JSONObject
import org.junit.After
import app.nook.home.Change
import app.nook.home.Shade
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.time.Duration
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** Talks to a stand-in for Google's server, so these need no key or internet. */
class GeminiTest {
    private val server = ServerSocket(0)
    private val replies = ArrayDeque<String>()
    private val requests = mutableListOf<JSONObject>()
    private val ran = mutableListOf<Command>()
    private val gemini = Gemini("PROMPT", "http://127.0.0.1:${server.localPort}")
    private val context = Context(LocalDateTime.of(2026, 12, 12, 15, 0), "Europe/London", timers = listOf("pasta, 4 minutes left"))

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                    val length = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
                    requests += JSONObject(String(input.readNBytes(length)))
                    val body = replies.removeFirst().toByteArray()
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body)
                }
            } catch (_: java.net.SocketException) { }
        }
    }

    @After fun stop() = server.close()

    private fun reply(vararg parts: String) { replies += """{"candidates":[{"content":{"role":"model","parts":[${parts.joinToString(",")}]}}]}""" }
    private fun text(t: String) = JSONObject().put("text", t).toString()
    private fun call(name: String, args: String = "{}") = """{"functionCall":{"name":"$name","args":$args,"id":"c1"},"thoughtSignature":"sig"}"""
    private fun ask(question: String) = runBlocking { gemini.ask(question, "key", context) { ran += it; "Device says done." } }

    @Test fun deviceDoesTheTaskAndSpeaksTheResult() {
        reply(text("I've set a timer for six minutes!"), call("set_timer", """{"seconds":360,"label":"Eggs timer"}"""))
        assertEquals("Device says done.", ask("time my eggs for six minutes"))
        assertEquals(listOf<Command>(Command.SetTimer(Duration.ofMinutes(6), "eggs")), ran)
    }

    @Test fun neverRepeatsAnInventedSuccess() {
        reply(text("Okay, I've set a timer for six minutes."))
        assertTrue("didn't go through" in ask("time my eggs for six minutes"))
        assertTrue(ran.isEmpty())
        // And it isn't shown its own mistake next time.
        reply(text("Paris."))
        ask("what's the capital of France")
        assertEquals(1, requests.last().getJSONArray("contents").length())
    }

    @Test fun answersAQuestionAskedAlongsideATask() {
        reply(call("set_timer", """{"seconds":360}"""), text("Six minutes gives a soft yolk."))
        assertEquals("Device says done. Six minutes gives a soft yolk.", ask("time eggs for six minutes, and will they be runny"))
    }

    @Test fun remembersHandOffsAsHandOffs() {
        reply(call("set_timer", """{"seconds":360}"""))
        ask("time my eggs")
        reply(text("Hello."))
        ask("hi")
        val contents = requests.last().getJSONArray("contents")
        assertEquals(listOf("user", "model", "user", "model", "user"), (0 until contents.length()).map { contents.getJSONObject(it).getString("role") })
        assertEquals("sig", contents.getJSONObject(1).getJSONArray("parts").getJSONObject(0).getString("thoughtSignature"))
        assertEquals("Device says done.", contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response").getString("result"))
    }

    @Test fun sendsPromptContextAndWhatTheDeviceJustDid() {
        gemini.handledOnDevice("set a pasta timer", "Pasta timer set for 5 minutes.")
        reply(text("Hello."))
        ask("hi")
        val system = requests.last().getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        listOf("PROMPT", "pasta, 4 minutes left", "Europe/London", "set a pasta timer").forEach { assertTrue(it, it in system) }
        assertFalse("town" in system)
    }

    @Test fun plainAnswersAreCleaned() {
        reply("""{"text":"hmm","thought":true}""", text("It's **Paris**."))
        assertEquals("It's Paris.", ask("capital of France"))
        replies += """{"promptFeedback":{"blockReason":"SAFETY"}}"""
        assertTrue("don't have an answer" in ask("something blocked"))
        assertTrue("key" in runBlocking { gemini.ask("hi", "", context) { "" } })
    }

    @Test fun badInputsDoNothing() {
        fun c(name: String, args: String) = Handoff.command(name, JSONObject(args))
        assertEquals(Command.PlayMusic(MusicRequest("Dance the Night", "Dua Lipa"), null), c("play_music", """{"title":"Dance the Night","artist":"Dua Lipa","app":null}"""))
        assertEquals(Command.PlayMusic(MusicRequest(query = "relaxing jazz"), "spotify"), c("play_music", """{"search":"relaxing jazz","app":"spotify"}"""))
        assertNull(c("play_music", "{}"))
        assertEquals(Command.SetMusicApp("Spotify"), c("set_default_music_app", """{"name":"Spotify"}"""))
        assertNull(c("set_default_music_app", "{}"))
        assertEquals(Command.PlayStation("Heart"), c("play_radio", """{"station":"Heart"}"""))
        assertEquals(Command.PlayStation(null), c("play_radio", "{}"))
        assertEquals(Command.PauseTimer("pasta", false), c("pause_timer", """{"label":"Pasta timer","action":"resume"}"""))
        assertNull(c("pause_timer", "{}"))
        assertNull(c("set_timer", """{"seconds":0}"""))
        assertNull(c("set_timer", """{"seconds":"soon"}"""))
        assertNull(c("set_volume", """{"percent":900}"""))
        assertNull(c("launch_rocket", "{}"))
        assertEquals(Command.ReminderNeedsTime, c("set_reminder", """{"text":"call mum","at":"later"}"""))
        assertEquals(Command.SetReminder("call my mum", LocalDateTime.of(2026, 12, 12, 18, 30)), c("set_reminder", """{"text":"Call my mum","at":"2026-12-12T18:30:00"}"""))
        assertEquals(Command.ShowCamera("front door"), c("show_camera", """{"name":"Front door"}"""))
        assertEquals(Command.ShowCamera(null), c("show_camera", "{}"))
        assertEquals(Command.Home("desk lamp", Change.Level(40)), c("control_home", """{"target":"Desk lamp","action":"set_percent","value":40}"""))
        assertEquals(Command.Home("heating", Change.Target(19.5)), c("control_home", """{"target":"heating","action":"set_temperature","value":19.5}"""))
        assertEquals(Command.Home("desk lamp", Change.Paint(Shade.BLUE)), c("control_home", """{"target":"desk lamp","action":"set_colour","colour":"blue"}"""))
        assertNull(c("control_home", """{"target":"desk lamp","action":"set_percent"}"""))
        assertNull(c("control_home", """{"target":"desk lamp","action":"explode"}"""))
        assertEquals(Command.Media(MediaAction.NEXT), c("control_playback", """{"action":"next"}"""))
    }

    @Test fun tellsClaimsFromAnswers() {
        listOf(
            "I've set a timer for five minutes.", "Sure, your pasta timer is set.", "Okay! I’ll remind you at six.", "Done, the lights are now turned off.",
            "I have turned off the kitchen lights.", "Setting a timer for ten minutes.", "I'm playing some music for you.", "Timer set for... okay, I've started your timer.",
            "I'll set a timer for that.",
        ).forEach { assertTrue(it, Handoff.claimsAction(it)) }
        listOf(
            "Boil them for six minutes for a soft yolk.", "Yes, your pasta timer is still running, with four minutes left.", "I can't set alarms yet.",
            "How long should I set the timer for?", "The first alarm clock was made in 1787.", "I can't control your lights yet.",
            "I'm a voice assistant, so I don't listen to music.", "Traffic lights are red, amber and green.", "Would you like me to set a timer?",
        ).forEach { assertFalse(it, Handoff.claimsAction(it)) }
    }
}
