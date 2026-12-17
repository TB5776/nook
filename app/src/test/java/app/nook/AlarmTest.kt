package app.nook

import app.nook.brain.Phrases
import app.nook.command.Command.*
import app.nook.command.Command
import app.nook.command.CommandParser
import app.nook.data.Alarm
import app.nook.data.Alarms
import app.nook.data.Night
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.*
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AlarmTest {
    /** A Saturday, mid-afternoon. */
    private val now = LocalDateTime.of(2026, 12, 12, 15, 0)
    private val weekdays = DayOfWeek.entries.take(5).toSet()
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, day, h, m)
    private fun check(vararg cases: Pair<String, Command?>) = cases.forEach { (said, want) -> assertEquals(said, want, CommandParser.parse(said, now)) }

    @Test fun setsOnce() = check(
        "set an alarm for seven" to SetAlarm(at(13, 7)),
        "Set an alarm for 7:30 a.m." to SetAlarm(at(13, 7, 30)),
        "wake me up at seven" to SetAlarm(at(13, 7)),
        "wake me up at half past six tomorrow morning" to SetAlarm(at(13, 6, 30)),
        "wake me up tomorrow at six" to SetAlarm(at(13, 6)),
        "wake me up tomorrow morning at seven fifteen" to SetAlarm(at(13, 7, 15)),
        "wake me up in twenty minutes" to SetAlarm(at(12, 15, 20)),
        "set an alarm for six p m" to SetAlarm(at(12, 18)),
        "set an alarm for four" to SetAlarm(at(12, 16)),
        "set a seven am alarm" to SetAlarm(at(13, 7)),
        "set an alarm for eight on monday" to SetAlarm(at(14, 8)),
        "set an alarm for monday morning at eight" to SetAlarm(at(14, 8)),
        "set an alarm for two pm on saturday" to SetAlarm(at(19, 14)),
        "set a swimming alarm for nine" to SetAlarm(at(13, 9), label = "swimming"),
        "set an alarm for nine called swimming" to SetAlarm(at(13, 9), label = "swimming"),
        "set an alarm called swimming for nine" to SetAlarm(at(13, 9), label = "swimming"),
        "set an alarm" to AlarmNeedsTime,
        "wake me up" to AlarmNeedsTime,
    )

    @Test fun setsRepeating() = check(
        "wake me up at seven every day" to SetAlarm(at(12, 7), DayOfWeek.entries.toSet()),
        "wake me up at seven every morning" to SetAlarm(at(12, 7), DayOfWeek.entries.toSet()),
        "set an alarm for quarter to seven on weekdays" to SetAlarm(at(12, 6, 45), weekdays),
        "set a weekday alarm for seven" to SetAlarm(at(12, 7), weekdays),
        "set an alarm every weekday at seven" to SetAlarm(at(12, 7), weekdays),
        "set an alarm for nine at weekends" to SetAlarm(at(12, 9), setOf(SATURDAY, SUNDAY)),
        "set an alarm for eight every monday and friday" to SetAlarm(at(12, 8), setOf(MONDAY, FRIDAY)),
        "set an alarm for eight on mondays and fridays" to SetAlarm(at(12, 8), setOf(MONDAY, FRIDAY)),
    )

    @Test fun managesAlarms() = check(
        "cancel my alarm" to CancelAlarm(),
        "turn off the alarm" to CancelAlarm(),
        "cancel all my alarms" to CancelAlarm(all = true),
        "cancel my seven am alarm" to CancelAlarm(SetAlarm(at(13, 7))),
        "cancel the alarm for seven" to CancelAlarm(SetAlarm(at(13, 7))),
        "delete my swimming alarm" to CancelAlarm(label = "swimming", forget = true),
        "what alarms do i have" to ListAlarms(),
        "what time is my alarm" to ListAlarms(),
        "when's my next alarm" to ListAlarms(),
        "do i have any alarms" to ListAlarms(),
        "show my alarms" to ListAlarms(show = true),
        "open alarms" to ListAlarms(show = true),
        "snooze" to Snooze(null),
        "snooze the alarm" to Snooze(null),
        "snooze for ten minutes" to Snooze(Duration.ofMinutes(10)),
        "five more minutes" to Snooze(Duration.ofMinutes(5)),
        "good night" to GoodNight,
        "go to sleep" to GoodNight,
        "nook go to sleep" to GoodNight,
        "you can go to sleep now" to GoodNight,
        "sleep mode" to GoodNight,
        "it's bedtime" to GoodNight,
        "wake up" to GoodMorning,
        "good morning" to GoodMorning,
        "turn on night mode" to NightMode(true),
        "turn off night mode" to NightMode(false),
    )

    @Test fun leavesTheRestAlone() = check(
        "who invented the alarm clock" to null,
        "how does a fire alarm work" to null,
        "play wake me up by avicii" to CommandParser.parse("play wake me up by avicii", now).also { assertTrue(it is PlayMusic) },
    )

    // --- When they go off ---

    private val london = ZoneId.of("Europe/London")
    private fun ms(t: LocalDateTime) = t.atZone(london).toInstant().toEpochMilli()
    private fun alarm(time: String, after: LocalDateTime, vararg days: DayOfWeek) = Alarm(1, LocalTime.parse(time), days.toSet(), after = ms(after))

    @Test fun findsTheNextTime() {
        assertEquals(ms(at(13, 7)), alarm("07:00", now).next(london))
        assertEquals(ms(at(12, 16)), alarm("16:00", now).next(london))
        assertEquals(ms(at(14, 7)), alarm("07:00", now, *weekdays.toTypedArray()).next(london))
        // Only on Saturdays, and this one has been.
        assertEquals(ms(at(19, 7)), alarm("07:00", now, SATURDAY).next(london))
        assertNull(alarm("07:00", now).copy(on = false).next(london))
        assertEquals(5L, alarm("07:00", now).copy(snoozedUntil = 5).next(london))
    }

    @Test fun keepsToTheClockWhenTheClocksChange() {
        val before = LocalDateTime.of(2027, 3, 27, 12, 0)
        val next = alarm("07:00", before).next(london)!!
        assertEquals(ms(LocalDateTime.of(2027, 3, 28, 7, 0)), next)
        assertEquals(18, Duration.ofMillis(next - ms(before)).toHours())
    }

    @Test fun onceMeansThatDay() {
        val early = at(12, 5)
        val tomorrow = Alarm.once(at(13, 7), "", ms(early), london)
        assertEquals(ms(at(13, 7)), tomorrow.next(london))
        assertNull(tomorrow.finished(ms(at(13, 7)), london))
        assertEquals(ms(at(13, 6, 40)), tomorrow.dawn(20, london))
    }

    @Test fun finishingMovesOn() {
        val daily = alarm("07:00", at(12, 5), *DayOfWeek.entries.toTypedArray())
        assertEquals(ms(at(13, 7)), daily.copy(ringingSince = ms(at(12, 7))).finished(ms(at(12, 7, 1)), london)!!.next(london))
        // Up before it went off, so it shouldn't.
        assertEquals(ms(at(13, 7)), daily.finished(ms(at(12, 6, 50)), london)!!.next(london))
    }

    @Test fun onlyMorningsGetASunrise() {
        assertNull(alarm("16:00", now).dawn(20, london))
        assertNull(alarm("07:00", now).dawn(0, london))
        assertNull(alarm("07:00", at(12, 6, 50)).dawn(20, london))
        assertNull(alarm("07:00", now).copy(sunrise = false).dawn(20, london))
    }

    @Test fun savesAndLoads() {
        val all = listOf(alarm("07:05", now, MONDAY, SUNDAY).copy(label = "Swimming", ringingSince = 4), alarm("22:00", now).copy(id = 2, on = false, sunrise = false, snoozedUntil = 9))
        assertEquals(all, Alarms.parse(Alarms.text(all)))
    }

    @Test fun nightCanCrossMidnight() {
        val from = LocalTime.of(22, 0); val to = LocalTime.of(7, 0)
        assertTrue(Night.between(LocalTime.of(23, 0), from, to))
        assertTrue(Night.between(LocalTime.of(6, 59), from, to))
        assertFalse(Night.between(LocalTime.of(7, 0), from, to))
        assertFalse(Night.between(LocalTime.of(12, 0), from, to))
        assertTrue(Night.between(LocalTime.of(2, 0), LocalTime.of(1, 0), to))
        assertFalse(Night.between(LocalTime.of(0, 30), LocalTime.of(1, 0), to))
    }

    @Test fun saysTheDays() {
        assertEquals("on weekdays", Phrases.days(weekdays))
        assertEquals("every Monday, Tuesday and Sunday", Phrases.days(setOf(SUNDAY, MONDAY, TUESDAY)))
    }
}
