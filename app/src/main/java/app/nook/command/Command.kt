package app.nook.command

import app.nook.home.Change
import app.nook.music.MusicRequest
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime

/** Everything Nook can do without going to the cloud. */
sealed interface Command {
    data class SetTimer(val length: Duration, val label: String?) : Command
    /** [label] null means "the timer", whichever one that is. */
    data class CancelTimer(val label: String?, val all: Boolean = false) : Command
    /** Pauses, or carries on if [paused] is false. */
    data class PauseTimer(val label: String?, val paused: Boolean) : Command
    data object TimerStatus : Command

    data class SetReminder(val text: String, val at: LocalDateTime) : Command
    /** We heard "remind me…" but no usable time. */
    data object ReminderNeedsTime : Command
    data object CancelReminders : Command
    data object ListReminders : Command

    /** Goes off once, at [at]. With [days] it repeats on those instead, and only the time of [at] counts. */
    data class SetAlarm(val at: LocalDateTime, val days: Set<DayOfWeek> = emptySet(), val label: String? = null) : Command
    data object AlarmNeedsTime : Command
    /** With nothing to say which, it's whichever is ringing or the only one. [forget] removes one that repeats, rather than switching it off. */
    data class CancelAlarm(val like: SetAlarm? = null, val label: String? = null, val all: Boolean = false, val forget: Boolean = false) : Command
    /** [show] puts them on the screen too. */
    data class ListAlarms(val show: Boolean = false) : Command
    /** Null for the usual length. */
    data class Snooze(val length: Duration?) : Command
    data class NightMode(val on: Boolean) : Command
    data object GoodNight : Command
    data object GoodMorning : Command

    data class Media(val action: MediaAction) : Command
    /** [app] is what they called it, if they said where to play it. */
    data class PlayMusic(val request: MusicRequest, val app: String?) : Command
    /** Which app plays music when they don't say. */
    data class SetMusicApp(val name: String) : Command
    /** [name] null means whichever station was on last. */
    data class PlayStation(val name: String?) : Command
    data object NearbyStations : Command
    /** From the list on screen, counting from 1. */
    data class PickStation(val number: Int) : Command
    data object WhatsPlaying : Command
    data object ShowPlayer : Command
    data class VolumeStep(val up: Boolean) : Command
    /** [percent] is 0–100. */
    data class VolumeSet(val percent: Int) : Command

    /** [certain] is false if [target] only might be something in their home, as in "turn on the tree". */
    data class Home(val target: String, val change: Change, val certain: Boolean = true) : Command
    data class HomeStatus(val target: String) : Command
    /** [room] is empty for wherever Nook is. */
    data class HomeTemperature(val room: String) : Command

    data object TellTime : Command
    data object TellDate : Command
    data class TellWeather(val tomorrow: Boolean) : Command

    data class OpenApp(val name: String) : Command
    data object MuteMic : Command
    data object Stop : Command
    /** "No thanks", "that's all": ends the conversation and touches nothing else. */
    data object Done : Command

    /** Recognised, but belongs to a later phase. Answered honestly rather than sent to Gemini. */
    /** Null for whoever is at the door. [certain] is false when it might not be about a camera at all. */
    data class ShowCamera(val target: String?, val certain: Boolean = true) : Command
    data object HideCamera : Command
}

enum class MediaAction { PLAY, PAUSE, NEXT, PREVIOUS }
