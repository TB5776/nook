package app.nook.brain

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Wording for things said aloud. */
object Phrases {
    /** "1 hour and 5 minutes". Drops seconds once there are hours. */
    fun length(d: Duration): String {
        val s = d.seconds.coerceAtLeast(0)
        val parts = buildList {
            unit(s / 3600, "hour")?.let(::add)
            unit(s % 3600 / 60, "minute")?.let(::add)
            if (s < 3600) unit(s % 60, "second")?.let(::add)
        }
        return if (parts.isEmpty()) "0 seconds" else parts.joinToString(" and ")
    }

    private fun unit(n: Long, name: String) = if (n == 0L) null else "$n $name${if (n == 1L) "" else "s"}"

    /** "4 PM", "7:05 PM". Written so the voice doesn't read out "four zero zero". */
    fun time(t: LocalDateTime): String =
        t.format(DateTimeFormatter.ofPattern(if (t.minute == 0) "h a" else "h:mm a", Locale.UK)).uppercase(Locale.UK)

    fun date(t: LocalDateTime): String = t.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))

    fun whenever(t: LocalDateTime, now: LocalDateTime): String = when (t.toLocalDate()) {
        now.toLocalDate() -> "at ${time(t)}"
        now.toLocalDate().plusDays(1) -> "tomorrow at ${time(t)}"
        else -> "on ${date(t)} at ${time(t)}"
    }

    /** "every day", "on weekdays", "every Monday and Friday". */
    fun days(days: Set<DayOfWeek>): String = when {
        days.size == 7 -> "every day"
        days == DayOfWeek.entries.take(5).toSet() -> "on weekdays"
        days == DayOfWeek.entries.drop(5).toSet() -> "at weekends"
        else -> days.sorted().map { it.getDisplayName(TextStyle.FULL, Locale.UK) }
            .let { "every " + if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last() }
    }

    /** "remind me to call my mum" is read back as "call your mum". */
    fun flipPerson(text: String): String = text.split(' ').joinToString(" ") {
        when (it) { "my" -> "your"; "me" -> "you"; "i" -> "you"; "i'm" -> "you're"; "mine" -> "yours"; else -> it }
    }
}
