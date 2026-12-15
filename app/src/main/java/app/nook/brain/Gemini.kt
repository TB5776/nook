package app.nook.brain

import app.nook.command.Command
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What's true right now, for Gemini to answer from. Anything null or empty is left out. */
data class Context(
    val now: LocalDateTime,
    val zone: String,
    val town: String = "",
    val weather: String? = null,
    val playing: String? = null,
    val timers: List<String> = emptyList(),
    val reminders: List<String> = emptyList(),
    val home: List<String> = emptyList(),
    val room: String = "",
    val alarms: List<String> = emptyList(),
)

/**
 * Open-ended conversation, using the user's own free-tier API key. Tasks the device can do come back as a
 * [Handoff] instead of an answer.
 */
class Gemini(private val prompt: String, private val endpoint: String = ENDPOINT, private val clock: () -> Long = System::currentTimeMillis) {
    /** Each entry is one exchange: what was said, any hand-offs and their results, and the reply. */
    private val history = ArrayDeque<List<JSONObject>>()
    private var lastTurnAt = 0L
    private var onDevice: Pair<String, String>? = null

    /** Remembers something the device handled by itself, so "make it ten instead" makes sense afterwards. */
    fun handledOnDevice(heard: String, reply: String) {
        forgetIfStale()
        onDevice = heard to reply
        lastTurnAt = clock()
    }

    /**
     * Returns something to say, or "" if a task was done that needs no words. [run] carries a task out and
     * returns what really happened.
     */
    suspend fun ask(question: String, key: String, context: Context, run: suspend (Command) -> String): String {
        if (key.isBlank()) return "I need a Gemini key to answer that. Swipe down and open settings to add one."
        forgetIfStale()
        val body = request(question, context).toString()
        return try {
            val (code, response) = withContext(Dispatchers.IO) { post(body, key) }
            if (code != 200) return failure(code, response)
            val content = contentIn(response) ?: return NO_ANSWER
            val calls = callsIn(content)
            val answer = answerIn(content)
            if (calls.isEmpty()) {
                if (answer == null) return NO_ANSWER
                // It said so without asking the device, so it didn't happen. Not remembered either, or it would learn from it.
                if (Handoff.claimsAction(answer)) return "Sorry, that didn't go through. Try asking another way."
                remember(listOf(message("user", question), message("model", answer)))
                return answer
            }
            val results = calls.map { call ->
                Handoff.command(call.optString("name"), call.optJSONObject("args") ?: JSONObject())?.let { run(it) } ?: "Sorry, I didn't catch all of that."
            }
            val spoken = (results + listOfNotNull(answer?.takeUnless(Handoff::claimsAction))).filter { it.isNotEmpty() }.joinToString(" ")
            // Kept as a real hand-off. As plain text, "Timer set" would teach it to just say that next time.
            val outcome = JSONArray(calls.zip(results) { call, result ->
                JSONObject().put("functionResponse", JSONObject().put("name", call.optString("name"))
                    .apply { if (call.has("id")) put("id", call.get("id")) }
                    .put("response", JSONObject().put("result", result.ifEmpty { "Done" })))
            })
            remember(listOf(message("user", question), content.put("role", "model"), JSONObject().put("role", "user").put("parts", outcome),
                message("model", spoken.ifEmpty { "Done." })))
            spoken
        } catch (_: IOException) {
            "I can't reach the internet right now."
        } catch (_: JSONException) {
            "Gemini sent back something I couldn't read."
        }
    }

    private fun forgetIfStale() {
        if (clock() - lastTurnAt <= FORGET_AFTER_MS) return
        history.clear()
        onDevice = null
    }

    private fun remember(exchange: List<JSONObject>) {
        history.addLast(exchange)
        while (history.size > MAX_TURNS) history.removeFirst()
        onDevice = null
        lastTurnAt = clock()
    }

    internal fun request(question: String, context: Context): JSONObject {
        val contents = JSONArray()
        history.forEach { exchange -> exchange.forEach(contents::put) }
        contents.put(message("user", question))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", parts("$prompt\n\n# Context block\n${describe(context)}")))
            .put("contents", contents)
            .put("tools", Handoff.declarations())
            .put("generationConfig", JSONObject()
                .put("maxOutputTokens", 500)
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")))
    }

    private fun describe(c: Context) = JSONObject()
        .put("current_time", c.now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.UK)))
        .put("timezone", c.zone)
        .put("town", c.town.ifEmpty { null })
        .put("weather", c.weather)
        .put("now_playing", c.playing)
        .put("active_timers", JSONArray(c.timers))
        .put("upcoming_reminders", JSONArray(c.reminders))
        .put("alarms", JSONArray(c.alarms))
        .put("home_devices", JSONArray(c.home))
        .put("room_nook_is_in", c.room.ifEmpty { null })
        .apply { onDevice?.let { (heard, reply) -> put("just_handled_by_device", JSONObject().put("user_said", heard).put("result", reply.ifEmpty { "Done" })) } }
        .toString(2)

    private fun message(role: String, text: String) = JSONObject().put("role", role).put("parts", parts(text))
    private fun parts(text: String) = JSONArray().put(JSONObject().put("text", text))

    private fun post(body: String, key: String): Pair<Int, String> {
        val connection = URL("$endpoint/$MODEL:generateContent").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** Flash-Lite has the most generous free daily quota and the quickest replies. */
        const val MODEL = "gemini-3.5-flash-lite"
        private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val MAX_TURNS = 6
        private const val FORGET_AFTER_MS = 5 * 60_000L

        private const val NO_ANSWER = "Sorry, I don't have an answer for that."

        internal fun contentIn(response: String): JSONObject? =
            JSONObject(response).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")

        private fun partsOf(content: JSONObject) =
            content.optJSONArray("parts")?.let { all -> (0 until all.length()).map(all::getJSONObject) }.orEmpty()

        internal fun callsIn(content: JSONObject) = partsOf(content).mapNotNull { it.optJSONObject("functionCall") }

        internal fun answerIn(content: JSONObject): String? = partsOf(content)
            .filterNot { it.optBoolean("thought") }
            .joinToString("") { it.optString("text") }
            // Models slip into markdown now and then, and the voice reads the asterisks out.
            .replace(Regex("[*_`#]+"), "").trim().ifEmpty { null }

        internal fun failure(code: Int, response: String): String = when {
            code == 429 -> "I've used up the free Gemini allowance for now. Try again a bit later."
            code == 401 || code == 403 || "API key" in response -> "Gemini didn't accept the key. Check it in settings."
            code >= 500 -> "Gemini is having trouble at the moment. Try again in a minute."
            else -> "Gemini turned that request down, with error $code."
        }
    }
}
