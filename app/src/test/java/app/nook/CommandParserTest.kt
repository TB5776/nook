package app.nook

import app.nook.command.*
import app.nook.command.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime

class CommandParserTest {
    /** A Saturday, mid-afternoon. */
    private val now = LocalDateTime.of(2026, 12, 12, 15, 0)
    private fun parse(s: String) = CommandParser.parse(s, now)
    private fun mins(n: Long) = Duration.ofMinutes(n)
    private fun today(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 12, h, m)
    private fun tomorrow(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 13, h, m)

    private fun check(vararg cases: Pair<String, Command?>) =
        cases.forEach { (said, want) -> assertEquals(said, want, parse(said)) }

    @Test fun setsTimers() = check(
        "set a timer for five minutes" to SetTimer(mins(5), null),
        "Hey Nook, set a timer for 5 minutes please." to SetTimer(mins(5), null),
        "timer for twenty five minutes" to SetTimer(mins(25), null),
        "set a ten minute timer" to SetTimer(mins(10), null),
        "set a ten minute pasta timer" to SetTimer(mins(10), "pasta"),
        "set a pasta timer for ten minutes" to SetTimer(mins(10), "pasta"),
        "set a timer for ten minutes for the pasta" to SetTimer(mins(10), "pasta"),
        "start a timer for an hour and a half" to SetTimer(mins(90), null),
        "set a timer for one hour and thirty minutes" to SetTimer(mins(90), null),
        "set a timer for half an hour" to SetTimer(mins(30), null),
        "set an hour timer" to SetTimer(mins(60), null),
        "set a half hour timer" to SetTimer(mins(30), null),
        "set a timer for two and a half minutes" to SetTimer(Duration.ofSeconds(150), null),
        "set a timer for ninety seconds" to SetTimer(Duration.ofSeconds(90), null),
    )

    @Test fun managesTimers() = check(
        "cancel the timer" to CancelTimer(null),
        "stop the pasta timer" to CancelTimer("pasta"),
        "pause the timer" to PauseTimer(null, true),
        "pause my pasta timer" to PauseTimer("pasta", true),
        "resume the pasta timer" to PauseTimer("pasta", false),
        "pause the music" to Media(MediaAction.PAUSE),
        "cancel all timers" to CancelTimer(null, all = true),
        "cancel all my timers" to CancelTimer(null, all = true),
        "how long is left on my timer" to TimerStatus,
        "how much time is left on the pasta timer" to TimerStatus,
        "how long left" to TimerStatus,
    )

    @Test fun setsReminders() = check(
        "remind me to call mum at seven" to SetReminder("call mum", today(19)),
        "remind me to call mum at seven a m" to SetReminder("call mum", tomorrow(7)),
        "remind me at half past six to take the bins out" to SetReminder("take the bins out", today(18, 30)),
        "remind me in ten minutes to check the oven" to SetReminder("check the oven", now.plusMinutes(10)),
        "remind me to check the oven in ten minutes" to SetReminder("check the oven", now.plusMinutes(10)),
        "remind me tomorrow at nine to do my homework" to SetReminder("do my homework", tomorrow(9)),
        "remind me to do my homework tomorrow at four" to SetReminder("do my homework", tomorrow(16)),
        "remind me to do my homework at four tomorrow" to SetReminder("do my homework", tomorrow(16)),
        "remind me tomorrow morning at six to run" to SetReminder("run", tomorrow(6)),
        "remind me to look at the stars at nine tonight" to SetReminder("look at the stars", today(21)),
        "remind me at quarter to eight to go to football" to SetReminder("go to football", today(19, 45)),
        "remind me to buy milk" to ReminderNeedsTime,
        "what are my reminders" to ListReminders,
    )

    @Test fun readsClockTimes() {
        fun at(s: String) = Numbers.parseWhen(s, now)
        assertEquals(today(19, 30), at("at seven thirty"))
        assertEquals(today(19, 5), at("seven oh five"))
        assertEquals(today(17, 20), at("twenty past five"))
        assertEquals(today(19, 30), at("half seven"))
        assertEquals(today(15, 30), at("three thirty"))
        assertEquals(tomorrow(3), at("three"))
        assertEquals(tomorrow(12), at("noon"))
        assertEquals(tomorrow(0), at("midnight"))
        assertEquals(tomorrow(0), at("twelve at night"))
        assertEquals(today(18, 45), at("18:45"))
        assertNull(at("the shops"))
    }

    @Test fun controlsMediaAndVolume() = check(
        "pause" to Media(MediaAction.PAUSE),
        "stop the music" to Media(MediaAction.PAUSE),
        "skip this song" to Media(MediaAction.NEXT),
        "next song" to Media(MediaAction.NEXT),
        "play the next song" to Media(MediaAction.NEXT),
        "play the previous song" to Media(MediaAction.PREVIOUS),
        "resume" to Media(MediaAction.PLAY),
        "turn it up" to VolumeStep(true),
        "volume down" to VolumeStep(false),
        "set the volume to fifty percent" to VolumeSet(50),
        "volume seven" to VolumeSet(70),
        "set volume to max" to VolumeSet(100),
    )

    @Test fun answersQuickQuestions() = check(
        "what time is it" to TellTime,
        "what's the date today" to TellDate,
        "what's the weather" to TellWeather(false),
        "what's the weather like tomorrow" to TellWeather(true),
        "will it rain tomorrow" to TellWeather(true),
        "open youtube" to OpenApp("youtube"),
        "stop" to Stop,
        "mute the mic" to MuteMic,
    )

    @Test fun showsCameras() = check(
        "show me the front door camera" to ShowCamera("front door camera"),
        "show the doorbell" to ShowCamera(null),
        "open my garden cam" to ShowCamera("garden cam"),
        "who's at the door" to ShowCamera(null),
        "is there anyone at the front door" to ShowCamera(null),
        "show me the garden" to ShowCamera("garden", certain = false),
        "close the camera" to HideCamera,
        "turn off the front door camera" to HideCamera,
    )

    @Test fun repairsMishearings() = check(
        "Sid a timer for five minutes" to SetTimer(mins(5), null),
        "Set a 15 minute pastor timer." to SetTimer(mins(15), "pasta"),
        "Cause the music" to Media(MediaAction.PAUSE),
        "Remind me to do my homework tomorrow and for" to SetReminder("do my homework", tomorrow(16)),
        "Remind me to call grandma at 6:30." to SetReminder("call grandma", today(18, 30)),
        "Sid Vicious was in which band?" to null,
        "What was the cause of the first world war?" to null,
    )

    @Test fun endsConversations() = check("No, thanks." to Done, "That's all." to Done, "thank you" to Done)

    @Test fun leavesOpenQuestionsForGemini() = check(
        "how long should i set a timer for boiled eggs" to null,
        "what is the best timer app" to null,
        "who invented the light bulb" to null,
        "what time is it in tokyo" to null,
        "what's the weather in paris" to null,
        "how many lights does a football pitch have" to null,
        "tell me a joke" to null,
        "why do people play football" to null,
        "" to null,
    )
}
