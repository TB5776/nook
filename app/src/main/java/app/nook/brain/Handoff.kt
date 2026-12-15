package app.nook.brain

import app.nook.command.Command
import app.nook.command.MediaAction
import app.nook.home.Change
import app.nook.home.Shade
import app.nook.music.MusicRequest
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/**
 * The tasks Gemini can hand back to the device. Each becomes the same [Command] the on-device parser makes, so
 * the same code carries it out and words the reply, and Gemini never gets to say something was done.
 */
internal object Handoff {
    private class Task(val name: String, val about: String, val inputs: JSONObject? = null, val required: List<String> = emptyList(), val command: (JSONObject) -> Command?)

    private fun inputs(vararg all: Pair<String, JSONObject>) = JSONObject().apply { all.forEach { (name, type) -> put(name, type) } }
    private fun type(type: String, about: String, vararg options: String) = JSONObject().put("type", type).put("description", about)
        .apply { if (options.isNotEmpty()) put("enum", JSONArray(options.toList())) }

    private val tasks = listOf(
        Task("set_timer", "Starts a countdown timer.",
            inputs("seconds" to type("INTEGER", "Total length in seconds"), "label" to type("STRING", "What it's for, such as \"pasta\". Leave out if not said.")),
            listOf("seconds")) { input ->
            input.optLong("seconds").takeIf { it in 1..86_400 }?.let { Command.SetTimer(Duration.ofSeconds(it), input.label()) }
        },
        Task("cancel_timer", "Cancels a running timer. With no label it means the only one running.",
            inputs("label" to type("STRING", "Which timer, from active_timers"), "all" to type("BOOLEAN", "True only if the user wants every timer cancelled"))) {
            Command.CancelTimer(it.label(), it.optBoolean("all"))
        },
        Task("pause_timer", "Pauses a running timer, or carries on with a paused one. With no label it means the only one.",
            inputs("label" to type("STRING", "Which timer, from active_timers"), "action" to type("STRING", "What to do", "pause", "resume")), listOf("action")) { input ->
            when (input.optString("action")) { "pause" -> true; "resume" -> false; else -> null }?.let { Command.PauseTimer(input.label(), it) }
        },
        Task("set_reminder", "Reminds the user of something once, at a set time.",
            inputs("text" to type("STRING", "What to remind them of, in their own words and starting with a verb, such as \"call my mum\""),
                "at" to type("STRING", "Local date and time, such as 2026-03-09T18:30")),
            listOf("text", "at")) { input ->
            val at = moment(input.optString("at"))
            val text = input.optString("text").trim().replaceFirstChar(Char::lowercase).removePrefix("to ")
            if (at == null || text.isEmpty()) Command.ReminderNeedsTime else Command.SetReminder(text, at)
        },
        Task("set_alarm", "Sets an alarm to wake the user or go off at a time of day, once or on certain days.",
            inputs("at" to type("STRING", "Local date and time it first goes off, such as 2026-03-09T07:00"),
                "repeat_on" to type("ARRAY", "Only if it repeats: the days").put("items", type("STRING", "A day", *DayOfWeek.entries.map { it.name.lowercase() }.toTypedArray())),
                "label" to type("STRING", "What it's for, such as \"swimming\". Leave out if not said.")), listOf("at")) { input ->
            val days = input.optJSONArray("repeat_on")?.let { all -> (0 until all.length()).mapNotNull { i -> DayOfWeek.entries.firstOrNull { it.name.equals(all.optString(i), ignoreCase = true) } } }.orEmpty()
            moment(input.optString("at"))?.let { Command.SetAlarm(it, days.toSet(), input.optString("label").lowercase().removeSuffix("alarm").trim().ifEmpty { null }) } ?: Command.AlarmNeedsTime
        },
        Task("cancel_alarm", "Cancels an alarm. With no inputs it means the only one.",
            inputs("time" to type("STRING", "Its time from alarms, as HH:MM on a 24-hour clock"), "label" to type("STRING", "Its name, if it has one"), "all" to type("BOOLEAN", "True only if the user wants every alarm cancelled"))) { input ->
            val time = input.optString("time").trim()
            val at = moment("2000-01-01T$time")
            if (time.isNotEmpty() && at == null) null
            else Command.CancelAlarm(at?.let { Command.SetAlarm(it) }, if (at == null) input.optString("label").lowercase().trim().ifEmpty { null } else null, input.optBoolean("all"))
        },
        Task("snooze_alarm", "Snoozes the alarm that's going off.", inputs("minutes" to type("INTEGER", "Only if the user said how long"))) { input ->
            Command.Snooze(input.optLong("minutes").takeIf { it in 1..120 }?.let(Duration::ofMinutes))
        },
        Task("set_night_mode", "Switches the dim red night clock on or off.", inputs("on" to type("BOOLEAN", "True for on")), listOf("on")) { Command.NightMode(it.optBoolean("on")) },
        Task("cancel_all_reminders", "Clears every reminder.") { Command.CancelReminders },
        Task("control_playback", "Controls whatever is already playing.",
            inputs("action" to type("STRING", "What to do", "play", "pause", "next", "previous")), listOf("action")) { input ->
            MediaAction.entries.firstOrNull { it.name.equals(input.optString("action"), ignoreCase = true) }?.let(Command::Media)
        },
        Task("play_music", "Plays a song, artist, album, playlist or kind of music. If it was only described, such as \"that song from the Barbie film\", work out which one is meant first.",
            inputs("title" to type("STRING", "Song title, if it's one song"), "artist" to type("STRING", "Artist, if known"),
                "search" to type("STRING", "What to search for when it isn't one song or artist, such as \"relaxing jazz\""),
                "app" to type("STRING", "Only if the user named an app"))) { input ->
            fun text(name: String) = if (input.isNull(name)) null else input.optString(name).trim().ifEmpty { null }
            val title = text("title"); val artist = text("artist"); val search = text("search")
            val request = if (title != null || artist != null) MusicRequest(title, artist) else search?.let { MusicRequest(query = it) }
            request?.let { Command.PlayMusic(it, text("app")) }
        },
        Task("set_default_music_app", "Changes which app plays music when the user doesn't name one. Only for a lasting change, not for playing one thing.",
            inputs("name" to type("STRING", "The app's name, such as \"Spotify\"")), listOf("name")) { input ->
            input.optString("name").trim().ifEmpty { null }?.let(Command::SetMusicApp)
        },
        Task("play_radio", "Plays a live radio station.", inputs("station" to type("STRING", "Its name. Leave out for whichever was on last."))) {
            Command.PlayStation(it.optString("station").trim().ifEmpty { null })
        },
        Task("show_nearby_stations", "Lists local radio stations on the screen.") { Command.NearbyStations },
        Task("set_volume", "Sets the volume.", inputs("percent" to type("INTEGER", "0 to 100")), listOf("percent")) { input ->
            input.optInt("percent", -1).takeIf { it in 0..100 }?.let(Command::VolumeSet)
        },
        Task("change_volume", "Turns the volume up or down a little.",
            inputs("direction" to type("STRING", "Which way", "up", "down")), listOf("direction")) { input ->
            when (input.optString("direction")) { "up" -> Command.VolumeStep(true); "down" -> Command.VolumeStep(false); else -> null }
        },
        Task("control_home", "Changes lights, heating, fans, plugs, TVs or speakers in the home. Call it once for each change.",
            inputs("target" to type("STRING", "One device's exact name from home_devices, or a group such as \"kitchen lights\", \"all the lights\" or \"everything\""),
                "action" to type("STRING", "What to do. Use up and down for a little brighter, warmer, faster or louder, or the opposite", "on", "off", "up", "down", "set_percent", "set_temperature", "set_colour"),
                "value" to type("NUMBER", "For set_percent, 0 to 100. For set_temperature, degrees Celsius"),
                "colour" to type("STRING", "For set_colour", *Shade.entries.map { it.title.lowercase() }.toTypedArray())), listOf("target", "action")) { input ->
            val value = input.optDouble("value").takeUnless { it.isNaN() }
            val change = when (input.optString("action")) {
                "on" -> Change.Power(true)
                "off" -> Change.Power(false)
                "up" -> Change.Step(true)
                "down" -> Change.Step(false)
                "set_percent" -> value?.takeIf { it in 0.0..100.0 }?.let { Change.Level(it.toInt()) }
                "set_temperature" -> value?.let(Change::Target)
                "set_colour" -> Shade.called(input.optString("colour").lowercase())?.let(Change::Paint)
                else -> null
            }
            input.optString("target").lowercase().trim().ifEmpty { null }?.let { target -> change?.let { Command.Home(target, it) } }
        },
        Task("open_app", "Opens an app on the device.", inputs("name" to type("STRING", "The app's name")), listOf("name")) { input ->
            input.optString("name").trim().ifEmpty { null }?.let(Command::OpenApp)
        },
        Task("show_camera", "Puts live video from a camera or doorbell on the screen.",
            inputs("name" to type("STRING", "Its exact name from home_devices. Leave out for whoever is at the door"))) { input ->
            Command.ShowCamera(input.optString("name").lowercase().trim().ifEmpty { null })
        },
    )

    /** For the "tools" part of a request. */
    fun declarations() = JSONArray().put(JSONObject().put("functionDeclarations", JSONArray(tasks.map { task ->
        JSONObject().put("name", task.name).put("description", task.about).apply {
            // Gemini rejects an empty list of inputs, so leave it out altogether.
            if (task.inputs != null) put("parameters", JSONObject().put("type", "OBJECT").put("properties", task.inputs)
                .apply { if (task.required.isNotEmpty()) put("required", JSONArray(task.required)) })
        }
    })))

    /** Null if there's no such task or its inputs make no sense. Nothing Gemini sends is trusted to be valid. */
    fun command(name: String, input: JSONObject): Command? = tasks.firstOrNull { it.name == name }?.command?.invoke(input)

    private fun moment(text: String) = try { LocalDateTime.parse(text.removeSuffix("Z")) } catch (_: DateTimeParseException) { null }

    private fun JSONObject.label() = optString("label").lowercase().trim().removeSuffix("timer").trim().ifEmpty { null }

    private const val THINGS = "timers?|reminders?|alarms?|lights?|lamp|fan|tv|heating|thermostat|volume|music|songs?|playlist"
    private val claim = Regex(
        "\\b(?:i've|i have|i'll|i will|i'm|i am) (?:just |now |also |gone ahead and )?" +
            "(?:set|setting|start|started|starting|add|added|adding|cancel|cancelled|cancelling|turn|turned|turning|paus|play|playing|create|created|stopped)\\w*\\b[^.!?]{0,60}\\b(?:$THINGS)\\b" +
            "|\\b(?:i'll|i will) remind you\\b" +
            "|^(?:(?:okay|ok|sure|done|right|got it|alright|no problem|of course|certainly)[,.! ]+)*(?:your |the |a )?[^.!?]{0,40}\\b(?:$THINGS) (?:is|are|has been|have been) (?:now |all )?(?:set|started|cancelled|paused|turned)\\b" +
            "|^(?:(?:okay|ok|sure|done|right|got it|alright)[,.! ]+)*(?:setting|starting|cancelling|turning|playing)\\b[^.!?]{0,60}\\b(?:$THINGS)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Whether an answer says a task was done. With no hand-off alongside it, that can't be true. */
    fun claimsAction(answer: String) = claim.containsMatchIn(answer.replace('’', '\''))
}
