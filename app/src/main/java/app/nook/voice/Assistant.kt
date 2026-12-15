package app.nook.voice

import android.util.Log
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import app.nook.Conversation
import app.nook.NookApp
import app.nook.Phase
import app.nook.R
import app.nook.brain.Context
import app.nook.brain.Gemini
import app.nook.brain.Phrases
import app.nook.command.Command
import app.nook.command.CommandParser
import app.nook.command.MediaAction
import app.nook.Show
import app.nook.data.Alarm
import app.nook.data.Doorbell
import app.nook.home.Device
import app.nook.home.Kind
import app.nook.music.MusicDirector
import app.nook.music.MusicListener
import app.nook.data.Apps
import app.nook.data.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** Decides what to do with what was heard: local commands first, Gemini for the rest. Main thread only. */
class Assistant(
    private val app: NookApp,
    private val scope: CoroutineScope,
    private val speaker: Speaker,
    private val ringer: Ringer,
    private val ears: Ears,
) {
    /** The microphone, as far as the assistant cares. */
    interface Ears {
        /** Returns false if the microphone is off or not ready. */
        fun listen(seconds: Int): Boolean
        fun cancel()
    }

    /** Another app using Nook as Android's speech recogniser. */
    interface Dictating {
        fun onStart()
        fun onPartial(text: String)
        fun onDone(text: String)
    }

    private val gemini = Gemini(app.resources.openRawResource(R.raw.gemini_prompt).bufferedReader().use { it.readText() })
    private val music = MusicDirector(app)
    private val audio = app.getSystemService(AudioManager::class.java)
    private var job: Job? = null
    private var dictating: Dictating? = null
    /** Replies since somebody last said the wake word or tapped. */
    private var turns = 0

    private var state: Conversation
        get() = app.conversation.value
        set(value) { app.conversation.value = value }

    fun onWake(byName: Boolean) {
        // A reply's follow-up can start just as the user puts Nook away.
        if (!byName && expected == Expecting.NOTHING) return ears.cancel()
        val followUp = !byName && expected == Expecting.FOLLOW_UP
        val forDictation = !byName && expected == Expecting.DICTATION
        expected = Expecting.NOTHING
        if (!forDictation) endDictation("")
        if (!followUp) turns = 0
        job?.cancel()
        // Quiet the room so the command can be heard. Ringing resumes unless it was "stop".
        ringer.stop()
        speaker.hush()
        if (forDictation) dictating?.onStart()
        else state = Conversation(Phase.LISTENING, reply = if (followUp) state.reply else "")
    }

    /** Start listening without the wake word. */
    fun listen() {
        expected = Expecting.COMMAND
        if (!ears.listen(SpeechPipeline.DEFAULT_WAIT_SECONDS)) expected = Expecting.NOTHING
    }

    /** Returns false if the microphone isn't available. */
    fun dictate(client: Dictating): Boolean {
        dismiss()
        dictating = client
        expected = Expecting.DICTATION
        return ears.listen(SpeechPipeline.DEFAULT_WAIT_SECONDS).also { if (!it) { dictating = null; expected = Expecting.NOTHING } }
    }

    fun stopDictating() {
        if (dictating == null) return
        dictating = null
        dismiss()
    }

    private fun endDictation(text: String) {
        val client = dictating ?: return
        dictating = null
        client.onDone(text)
    }

    private enum class Expecting { NOTHING, COMMAND, FOLLOW_UP, DICTATION }
    private var expected = Expecting.NOTHING

    fun onPartial(text: String) {
        dictating?.let { return it.onPartial(text) }
        if (state.phase == Phase.LISTENING) state = state.copy(heard = text)
    }

    fun onCommand(text: String) {
        if (dictating != null) {
            endDictation(text)
            return dismiss()
        }
        if (state.phase != Phase.LISTENING) return
        if (text.isEmpty()) return dismiss()
        job = scope.launch {
            state = Conversation(Phase.THINKING, text)
            // "Announce dinner's ready in the kitchen", or something for the Nook in another room.
            app.cloud.forOtherRooms(text)?.let { return@launch say(it, text) }
            val command = CommandParser.parse(text, LocalDateTime.now())?.takeUnless {
                it is Command.Home && !it.certain && !app.home.knows(it.target) || it is Command.ShowCamera && !it.certain && app.home.camera(it.target).first == null || it is Command.HomeTemperature && it.room.isNotEmpty() && !app.home.hasRoom(it.room)
            }
            val reply = if (command != null) run(command).also { if (command != Command.Done) gemini.handledOnDevice(text, it) }
                else gemini.ask(text, app.settings.values.value.geminiKey, context()) { run(it) }
            if (reply.isEmpty()) dismiss() else say(reply, text, carryOn = command != Command.MuteMic && command != Command.GoodNight && command !is Command.Snooze)
        }
    }

    /** Reads out a message from the web app or another room, interrupting whatever was being said. */
    fun announce(text: String) {
        job?.cancel()
        if (state.phase == Phase.LISTENING || expected != Expecting.NOTHING) ears.cancel()
        expected = Expecting.NOTHING
        say(text)
    }

    /** Carries out something said to the Nook in another room, as if it had been heard here. */
    fun perform(text: String) {
        onWake(byName = true)
        onCommand(text)
    }

    /** Puts the assistant away, e.g. when the user taps outside it. */
    fun dismiss() {
        job?.cancel()
        if (state.phase == Phase.LISTENING || expected != Expecting.NOTHING) ears.cancel()
        expected = Expecting.NOTHING
        speaker.stop()
        state = Conversation()
        resumeRinging()
    }

    /** With [carryOn], listens again afterwards so the conversation can continue without the wake word. */
    private fun say(reply: String, heard: String = "", carryOn: Boolean = false) {
        state = Conversation(Phase.REPLYING, heard, reply)
        speaker.speak(reply) {
            job = scope.launch {
                val seconds = app.settings.values.value.followUpSeconds
                // The limit stops a television from chatting to Nook all evening.
                // With music on, it would only hear the singing.
                if (carryOn && seconds > 0 && app.player.now.value?.playing != true && ++turns <= MAX_TURNS) {
                    delay(ECHO_MS)
                    expected = Expecting.FOLLOW_UP
                    if (ears.listen(seconds)) return@launch
                    expected = Expecting.NOTHING
                }
                delay(READ_MS)
                dismiss()
            }
        }
    }

    // --- Alarms, timers and reminders going off ---

    private val timerRinging get() = app.schedule.items.value.any { it.kind == Item.Kind.TIMER && it.ringing }

    /** Called about once a second by the service. */
    fun tick() {
        val now = System.currentTimeMillis()
        // Don't leave a timer sounding all day in an empty house.
        app.schedule.remove { it.kind == Item.Kind.TIMER && it.ringing && now - it.dueAt > RING_LIMIT_MS }
        if (app.alarms.ringDue(now)) {
            wakeScreen()
            if (state.phase != Phase.LISTENING) ring()
        }
        val alarm = app.alarms.ringing().isNotEmpty()
        // A window over the other app won't do here, as some apps hide those and there'd be no way to stop it.
        if (alarm && !opened && !app.homeVisible.value) music.open()
        opened = alarm
        if (timerRinging || alarm) ringer.level = loudness(now) else ringer.stop()
        val dawning = dawning(now).map { it.id }
        if ((dawning - dawned).isNotEmpty()) wakeScreen()
        dawned = dawning

        val due = app.schedule.ringDue(now)
        if (due.any { it.kind == Item.Kind.TIMER } && state.phase != Phase.LISTENING) ring()
        val reminders = due.filter { it.kind == Item.Kind.REMINDER }
        if (reminders.isNotEmpty()) {
            job?.cancel()
            ears.cancel()
            say("Here's your reminder: " + reminders.joinToString(", and ") { Phrases.flipPerson(it.label) })
        }
    }

    /** Somebody pressed [bell]. */
    fun doorbell(bell: Device) {
        val choice = app.settings.values.value.doorbell
        Log.i("Nook", "Doorbell: $choice, ${state.phase}")
        if (choice == Doorbell.OFF) return
        wakeScreen()
        if (choice == Doorbell.SHOW) {
            app.cameras.open(bell, rang = true)
            if (!app.homeVisible.value) music.open()
        }
        // Don't talk over an alarm, or cut somebody off.
        if (state.phase != Phase.IDLE || timerRinging || app.alarms.ringing().isNotEmpty()) return
        val words = if (app.home.devices.count { it.kind == Kind.DOORBELL } > 1) "There's someone at the ${bell.name.lowercase().removeSuffix(" doorbell")}." else "There's someone at the door."
        // Only out loud if the picture's up, as the words would cover whoever it is.
        if (choice == Doorbell.SHOW) speaker.speak(words) {} else say(words)
    }

    fun dismissItem(id: Long) {
        app.schedule.remove { it.id == id }
        quieten()
    }

    fun pauseItem(id: Long, paused: Boolean) = app.schedule.pause(listOf(id), paused, System.currentTimeMillis())

    /** Also called when the service restarts with something still ringing. */
    fun resumeRinging() {
        if (timerRinging || app.alarms.ringing().isNotEmpty()) ring()
    }

    private fun ring() {
        ringer.level = loudness(System.currentTimeMillis())
        ringer.start()
    }

    private fun quieten() { if (!timerRinging && app.alarms.ringing().isEmpty()) ringer.stop() }

    /** An alarm starts gently and takes a minute to reach full volume. A timer is loud from the start. */
    private fun loudness(now: Long): Float {
        val since = app.alarms.ringing().minOfOrNull { it.ringingSince ?: now }
        return if (timerRinging || since == null) 1f else (0.06f + 0.94f * (now - since) / RAMP_MS).coerceIn(0.06f, 1f)
    }

    /** Alarms whose sunrise has begun. */
    private fun dawning(now: Long) = app.settings.values.value.sunriseMinutes.let { minutes -> app.alarms.all.value.filter { (it.dawn(minutes) ?: Long.MAX_VALUE) <= now } }
    private var dawned = emptyList<Long>()
    private var opened = false

    /** Nook's own screen stays on, but another app may have let it go off. */
    @Suppress("DEPRECATION") // The replacement only works from inside an activity.
    fun wakeScreen() {
        val power = app.getSystemService(PowerManager::class.java)
        if (!power.isInteractive) power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "nook:alarm").acquire(WAKE_MS)
    }

    /** Stops whatever alarm is going off. */
    fun stopAlarm() = finishAlarms(app.alarms.ringing().map { it.id })

    /** Already up, so there's no need for the alarm that was about to go off. */
    fun upEarly() = finishAlarms(dawning(System.currentTimeMillis()).map { it.id })

    private fun finishAlarms(ids: List<Long>) {
        if (ids.isEmpty()) return
        app.alarms.finish(ids, System.currentTimeMillis())
        quieten()
        if (LocalDateTime.now().hour in MORNING) {
            app.night.set(false)
            music.show(Show.MORNING)
        }
    }

    /** Returns false if nothing was ringing. */
    fun snoozeAlarm(length: Duration = Duration.ofMinutes(app.settings.values.value.snoozeMinutes.toLong())): Boolean {
        val ids = app.alarms.ringing().map { it.id }
        if (ids.isEmpty()) return false
        app.alarms.snooze(ids, System.currentTimeMillis() + length.toMillis())
        quieten()
        return true
    }

    private fun context(): Context {
        val now = LocalDateTime.now()
        val items = app.schedule.items.value
        return Context(
            now, ZoneId.systemDefault().id, app.settings.values.value.city,
            app.weather.weather.value?.let { "${weather(tomorrow = false)} ${weather(tomorrow = true)}" },
            app.player.now.value?.let { "${it.describe()}${if (it.playing) "" else ", paused"}" },
            items.filter { it.kind == Item.Kind.TIMER }.map {
                val left = if (it.ringing) "finished and ringing" else "${Phrases.length(Duration.ofMillis(it.left(System.currentTimeMillis())))} left${if (it.paused) ", paused" else ""}"
                "${it.label.ifEmpty { "unnamed" }}, set for ${Phrases.length(Duration.ofMillis(it.length))}, $left"
            },
            items.filter { it.kind == Item.Kind.REMINDER }.map { "${it.label}, ${Phrases.whenever(at(it.dueAt), now)}" },
            app.home.forGemini(), app.settings.values.value.room, app.alarms.all.value.map { about(it, now) + if (it.on) "" else ", switched off" },
        )
    }

    // --- Commands. Each returns what to say, or "" to say nothing. ---

    private suspend fun run(command: Command): String {
        val now = LocalDateTime.now()
        return when (command) {
            is Command.SetTimer -> setTimer(command)
            is Command.CancelTimer -> cancelTimer(command)
            Command.TimerStatus -> timerStatus()
            is Command.PauseTimer -> pauseTimer(command)
            is Command.SetReminder -> if (!command.at.isAfter(now)) "That time has already passed. When should I remind you?" else {
                app.schedule.add(Item.Kind.REMINDER, command.text, command.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                "Okay, I'll remind you ${Phrases.whenever(command.at, now)} to ${Phrases.flipPerson(command.text)}."
            }
            Command.ReminderNeedsTime -> "When should I remind you? Try saying, remind me to call Mum at seven."
            Command.CancelReminders -> {
                val n = app.schedule.remove { it.kind == Item.Kind.REMINDER }.size
                if (n == 0) "You don't have any reminders." else "I've cleared your reminders."
            }
            Command.ListReminders -> {
                val list = app.schedule.items.value.filter { it.kind == Item.Kind.REMINDER }
                if (list.isEmpty()) "You don't have any reminders." else list.joinToString(". ", postfix = ".") {
                    val at = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.dueAt), ZoneId.systemDefault())
                    "${Phrases.flipPerson(it.label)}, ${Phrases.whenever(at, now)}".replaceFirstChar(Char::uppercase)
                }
            }
            is Command.SetAlarm -> setAlarm(command, now)
            Command.AlarmNeedsTime -> "What time should I set it for? Try saying, wake me up at seven."
            is Command.CancelAlarm -> cancelAlarm(command)
            is Command.ListAlarms -> app.alarms.all.value.filter { it.on }.let { on ->
                if (command.show) music.show(Show.ALARMS)
                if (on.isEmpty()) "You don't have any alarms set." else on.joinToString(", and ", "You have ${if (on.size == 1) "an alarm" else "${on.size} alarms"}: ", ".") { about(it, now) }
            }
            is Command.Snooze -> (command.length ?: Duration.ofMinutes(app.settings.values.value.snoozeMinutes.toLong())).let {
                if (snoozeAlarm(it)) "Okay, ${Phrases.length(it)} more." else "There's no alarm going off."
            }
            is Command.NightMode -> {
                app.night.set(command.on)
                if (command.on) "Night mode is on." else "Night mode is off."
            }
            Command.GoodNight -> {
                app.night.set(true)
                val next = app.alarms.next()?.next()?.let(::at)?.takeIf { it.isBefore(now.plusDays(1)) }
                if (next == null) "Good night." else "Good night. Your alarm is set for ${Phrases.time(next)}."
            }
            Command.GoodMorning -> {
                finishAlarms(app.alarms.ringing().map { it.id } + dawning(System.currentTimeMillis()).map { it.id })
                if (now.hour !in MORNING) "Hello. It's ${Phrases.time(now)}." else {
                    app.night.set(false)
                    music.show(Show.MORNING)
                    "Good morning. It's ${Phrases.time(now)}." + if (app.weather.weather.value == null) "" else " " + weather(tomorrow = false)
                }
            }
            is Command.Media -> media(command.action)
            is Command.PlayMusic -> music.play(command.request, command.app)
            is Command.SetMusicApp -> music.setDefault(command.name)
            is Command.PlayStation -> music.station(command.name)
            Command.NearbyStations -> music.nearby()
            is Command.PickStation -> music.pick(command.number)
            Command.WhatsPlaying -> app.player.now.value?.takeIf { it.playing }?.let { "This is ${it.describe()}." }
                ?: if (MusicListener.allowed(app)) "Nothing is playing." else "I can only tell what's playing once you allow it in settings, under Music."
            Command.ShowPlayer -> music.show()
            is Command.VolumeStep -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (command.up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ""
            }
            is Command.VolumeSet -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * command.percent / 100.0).roundToInt(), AudioManager.FLAG_SHOW_UI)
                ""
            }
            is Command.Home -> app.home.handle(command.target, command.change)
            is Command.HomeStatus -> app.home.describe(command.target)
            is Command.HomeTemperature -> app.home.temperature(command.room)
            Command.TellTime -> "It's ${Phrases.time(now)}."
            Command.TellDate -> "It's ${Phrases.date(now)}."
            is Command.TellWeather -> weather(command.tomorrow)
            is Command.OpenApp -> open(command.name)
            Command.MuteMic -> {
                app.settings.change { it.copy(micMuted = true) }
                "The microphone is off. Long press the pill at the top of the screen to turn it back on."
            }
            Command.Stop -> stop()
            Command.Done -> ""
            is Command.ShowCamera -> {
                val (camera, why) = app.home.camera(command.target)
                if (camera == null) why else if (!camera.online) "${camera.name} isn't responding." else {
                    app.cameras.open(camera)
                    if (!app.homeVisible.value) music.open()
                    ""
                }
            }
            Command.HideCamera -> if (app.cameras.watching.value == null) "I can show cameras, but I can't switch them on or off." else { app.cameras.close(); "" }
        }
    }

    private fun at(ms: Long) = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), ZoneId.systemDefault())

    /** "tomorrow at 7 AM", "7 AM on weekdays, swimming". */
    private fun about(alarm: Alarm, now: LocalDateTime): String {
        val time = when {
            alarm.ringing -> "ringing now"
            alarm.snoozedUntil != null -> "snoozed until ${Phrases.time(at(alarm.snoozedUntil))}"
            alarm.days.isNotEmpty() || !alarm.on -> "${Phrases.time(now.with(alarm.time))} ${if (alarm.days.isEmpty()) "once" else Phrases.days(alarm.days)}"
            else -> Phrases.whenever(at(alarm.next()!!), now)
        }
        return time + if (alarm.label.isEmpty()) "" else ", called ${alarm.label}"
    }

    private fun setAlarm(c: Command.SetAlarm, now: LocalDateTime): String {
        if (c.days.isEmpty() && !c.at.isAfter(now)) return "That time has already passed. When should I set it for?"
        val ms = System.currentTimeMillis()
        app.alarms.save(if (c.days.isEmpty()) Alarm.once(c.at, c.label.orEmpty(), ms) else Alarm(time = c.at.toLocalTime(), days = c.days, label = c.label.orEmpty(), after = ms))
        return "Alarm set for " + (if (c.days.isEmpty()) Phrases.whenever(c.at, now).removePrefix("at ").removePrefix("on ") else "${Phrases.time(c.at)} ${Phrases.days(c.days)}") + "."
    }

    private fun cancelAlarm(c: Command.CancelAlarm): String {
        val all = app.alarms.all.value.filter { it.on || c.forget }
        if (all.isEmpty()) return "You don't have any alarms set."
        val like = c.like
        val chosen = when {
            c.all -> all
            like != null -> all.filter { it.time == like.at.toLocalTime() }.ifEmpty { all.filter { it.time == like.at.toLocalTime().plusHours(12) } }
                .filter { like.days.isEmpty() || it.days == like.days }
            c.label != null -> Apps.match(c.label, all.map { it.label })?.let { listOf(all[it]) } ?: all.filter { c.label in Phrases.days(it.days).lowercase() && it.days.isNotEmpty() }
            // Whatever is making a noise is what they mean.
            else -> all.filter { it.ringing }.ifEmpty { all.filter { it.snoozedUntil != null } }.ifEmpty { all }
        }
        if (chosen.isEmpty()) return "I can't find that alarm."
        if (chosen.size > 1 && !c.all) return "You have ${chosen.size} alarms. Say which one by its time."
        val (live, waiting) = chosen.partition { (it.ringing || it.snoozedUntil != null) && !c.forget }
        if (live.isNotEmpty()) finishAlarms(live.map { it.id })
        val (gone, off) = waiting.partition { it.days.isEmpty() || c.forget }
        app.alarms.delete(gone.map { it.id })
        app.alarms.switch(off.map { it.id }, false, System.currentTimeMillis())
        quieten()
        if (chosen.size > 1) return "I've cancelled ${chosen.size} alarms."
        if (waiting.isEmpty()) return ""
        val time = Phrases.time(LocalDateTime.now().with(chosen[0].time))
        return if (off.isNotEmpty()) "I've switched off your $time alarm ${Phrases.days(off[0].days)}." else "I've cancelled your $time alarm."
    }

    private fun setTimer(c: Command.SetTimer): String {
        val length = c.length.toMillis()
        app.schedule.add(Item.Kind.TIMER, c.label.orEmpty(), System.currentTimeMillis() + length, length)
        return "${c.label?.let { "$it timer" } ?: "timer"} set for ${Phrases.length(c.length)}.".replaceFirstChar(Char::uppercase)
    }

    private fun cancelTimer(c: Command.CancelTimer): String {
        val timers = app.schedule.items.value.filter { it.kind == Item.Kind.TIMER }
        if (timers.isEmpty()) return "There aren't any timers running."
        val chosen = if (c.all) timers else choose(c.label, timers) ?: return cantTell(c.label, timers)
        val ids = chosen.map { it.id }
        app.schedule.remove { it.id in ids }
        return if (chosen.size == 1) "Timer cancelled." else "${chosen.size} timers cancelled."
    }

    private fun pauseTimer(c: Command.PauseTimer): String {
        val timers = app.schedule.items.value.filter { it.kind == Item.Kind.TIMER && !it.ringing }
        if (timers.isEmpty()) return "There aren't any timers running."
        // With several, the one that isn't already paused, or is, must be the one they mean.
        val likely = timers.filter { it.paused != c.paused }
        val chosen = choose(c.label, if (c.label == null && likely.isNotEmpty()) likely else timers) ?: return cantTell(c.label, timers)
        app.schedule.pause(chosen.map { it.id }, c.paused, System.currentTimeMillis())
        val left = Phrases.length(Duration.ofSeconds((chosen[0].left(System.currentTimeMillis()) + 500) / 1000))
        return if (c.paused) "Timer paused, with $left left." else "Timer running again, with $left left."
    }

    /** The timers meant by [label], or null if that isn't clear. */
    private fun choose(label: String?, timers: List<Item>): List<Item>? = when {
        label != null -> Apps.match(label, timers.map { it.label })?.let { listOf(timers[it]) }
        timers.size == 1 -> timers
        // Whatever is making a noise is what they mean.
        timers.any { it.ringing } -> timers.filter { it.ringing }
        else -> null
    }

    private fun cantTell(label: String?, timers: List<Item>) =
        if (label != null) "I can't find a $label timer." else "There are ${timers.size} timers. Say which one by its name."

    private fun timerStatus(): String {
        val now = System.currentTimeMillis()
        val timers = app.schedule.items.value.filter { it.kind == Item.Kind.TIMER && !it.ringing }
        if (timers.isEmpty()) return "There aren't any timers running."
        return timers.joinToString(", and ", postfix = ".") {
            val left = Phrases.length(Duration.ofSeconds((it.left(now) + 500) / 1000))
            val paused = if (it.paused) ", paused" else ""
            if (timers.size == 1) "$left left$paused" else "$left left on the ${it.label.ifEmpty { Phrases.length(Duration.ofMillis(it.length)) }} timer$paused"
        }
    }

    /** Play, pause or skip whatever has the music. */
    fun media(action: MediaAction): String = app.player.control(action)

    private fun stop(): String {
        if (app.cameras.watching.value != null && app.alarms.ringing().isEmpty() && !timerRinging) { app.cameras.close(); return "" }
        val rang = app.schedule.remove { it.ringing }.isNotEmpty() || app.alarms.ringing().isNotEmpty()
        stopAlarm()
        val on = app.player.now.value?.let { it.playing || it.loading } ?: audio.isMusicActive
        if (!rang && on) media(MediaAction.PAUSE)
        return ""
    }

    private fun weather(tomorrow: Boolean): String {
        if (app.settings.values.value.latitude == null) return "I don't know where you are. Swipe down and set your town in settings."
        val w = app.weather.weather.value ?: return "I can't get the weather right now."
        val day = if (tomorrow) w.tomorrow else w.today
        val rain = if (day.rainChance >= 30) " There's a ${day.rainChance} percent chance of rain." else ""
        return if (tomorrow) "Tomorrow looks ${day.sky.words}, with a high of ${day.high} and a low of ${day.low}.$rain"
        else "It's ${w.temperature} degrees and ${w.sky.words}, with a high of ${day.high} today.$rain"
    }

    private suspend fun open(name: String): String {
        val installed = withContext(Dispatchers.Default) { Apps.installed(app) }
        val match = Apps.match(name, installed.map { it.label }) ?: return "I can't find an app called $name."
        val intent = app.packageManager.getLaunchIntentForPackage(installed[match].packageName)
            ?: return "I couldn't open ${installed[match].label}."
        // Android silently ignores launches from the background unless this permission is held.
        if (!app.homeVisible.value && !SystemSettings.canDrawOverlays(app)) {
            return "To open apps while another is on screen, allow Nook to display over other apps in settings."
        }
        app.opened = installed[match].packageName
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ""
    }

    private companion object {
        const val RING_LIMIT_MS = 10 * 60_000L
        /** How long an alarm takes to reach full volume. */
        const val RAMP_MS = 60_000f
        const val WAKE_MS = 20_000L
        val MORNING = 4..11
        const val MAX_TURNS = 10
        /** Lets the end of the reply die away so the microphone doesn't catch it. */
        const val ECHO_MS = 250L
        const val READ_MS = 3_000L
    }
}
