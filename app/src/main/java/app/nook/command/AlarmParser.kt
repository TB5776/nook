package app.nook.command

import java.time.DayOfWeek
import java.time.DayOfWeek.*
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** "Wake me up at seven on weekdays", and the rest of what can be said about alarms. Expects normalised words. */
internal object AlarmParser {
    private fun re(pattern: String) = Regex("^(?:$pattern)$")

    private val WEEKDAYS = setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY)
    private val WEEKEND = setOf(SATURDAY, SUNDAY)
    private val names = DayOfWeek.entries.associateBy { it.name.lowercase() }
    private val DAY = names.keys.joinToString("|", "(?:", ")")

    private val wake = re("wake (?:me|us)(?: up)?(?: (.+))?")
    private val set = re("(?:(?:set|make|create|add|start|give me|put on|i need|i want) )?(?:(?:an?|my|the|another|new) )*(?:(.+?) )?alarms?(?: (.+))?")
    private val verb = Regex("^(?:set|make|create|add|start|give me|put on|i need|i want) ")
    private val cancel = re("(cancel|delete|remove|clear|turn off|switch off|stop|disable|turn|switch) (?:(all|every|both) )?(?:of )?(?:(?:the|my|that|all) )*(?:(.+?) )?(alarms?)(?: (.+))?")
    private val list = re("(?:what|which|when|how many)(?: time)?(?:'s| is| are| do| have)? .*\\balarms?\\b.*|(?:show|list|check|open|read)(?: me)? (?:the |my |all )*alarms?|(?:do i have|have i got|is there|are there|is) (?:any |an |my )?alarms?(?: .*)?")
    private val snooze = re("snooze(?: (?:the |my |that )?(?:alarm|it))?(?: for)?(?: (.+?))?(?: more)?|(?:give me |let me sleep (?:for )?)?(.+?) more (minutes?)(?: sleep)?")

    fun parse(t: String, now: LocalDateTime): Command? {
        if (t.startsWith("snooze") || " more minute" in t) snooze.matchEntire(t)?.let { m ->
            val (after, more) = m.destructured
            if (after.isEmpty() && more.isEmpty()) return Command.Snooze(null)
            return Numbers.parseDuration(after.ifEmpty { "$more minutes" })?.let(Command::Snooze)
        }
        wake.matchEntire(t)?.let { m ->
            val tail = m.groupValues[1]
            return if (tail.isEmpty()) Command.AlarmNeedsTime else time(tail, now, 4..11)
        }
        if ("alarm" !in t) return null
        cancel.matchEntire(t)?.let { m ->
            val (word, all, before, noun, after) = m.destructured
            // "Turn the alarm off."
            if (word == "turn" || word == "switch") return if (before.isEmpty() && after == "off") Command.CancelAlarm(forget = false) else null
            val every = all.isNotEmpty() || noun == "alarms" && before.isEmpty() && after.isEmpty()
            val which = (after.replace(Regex("^(?:for|at|called|named) "), "")).ifEmpty { before }.removeSuffix("'s")
            val at = which.takeIf { it.isNotEmpty() }?.let { time(it, now, 5..11) }
            return Command.CancelAlarm(at, which.takeIf { it.isNotEmpty() && at == null }, every, forget = word in setOf("delete", "remove"))
        }
        if (list.matches(t)) return Command.ListAlarms(show = t.startsWith("show") || t.startsWith("open"))
        val (before, after) = (set.matchEntire(t) ?: return null).destructured
        return set(before, after, now) ?: Command.AlarmNeedsTime.takeIf { verb.containsMatchIn(t) && after.isEmpty() }
    }

    private fun set(before: String, after: String, now: LocalDateTime): Command? {
        var rest = after
        var label: String? = null
        Regex("(?:^|.* )(?:called|named) (?:the |my )?(.+)").matchEntire(rest)?.let { m ->
            label = m.groupValues[1]
            rest = rest.removeSuffix(m.groupValues[1]).trim().split(' ').let { if (it.last() in setOf("the", "my")) it.dropLast(1) else it }.dropLast(1).joinToString(" ")
            // "Called swimming for seven."
            if (rest.isEmpty()) Regex("(.+?) ((?:for|at|in|on) .+)").matchEntire(label)?.let { label = it.groupValues[1]; rest = it.groupValues[2] }
        }
        if (before.isEmpty()) return time(rest, now, 5..11)?.copy(label = label)
        // What's said before "alarm" may be the time, the days or a name.
        time("$before $rest".trim(), now, 5..11)?.let { return it.copy(label = label) }
        time("$rest $before".trim(), now, 5..11)?.let { return it.copy(label = label) }
        return time(rest, now, 5..11)?.copy(label = label ?: before)
    }

    private val every = Regex(" ?\\b(?:on |at |for )?(?:every|each) (day|morning|night|evening|weekday|weekend|(?:$DAY(?:,? and |,? )?)+)(?= |$)| ?\\b(daily)\\b| ?\\b(?:on |at |for )?(?:the )?(weekdays?|week days|weekends?|school days|(?:${DAY}s(?:,? and |,? )?)+)(?= |$)| ?\\b(monday to friday)\\b")
    private val one = Regex(" ?\\b(?:on |this |next )*($DAY)(?= |$)")

    /** [mornings] are the hours that mean the morning unless they say otherwise. */
    fun time(text: String, now: LocalDateTime, mornings: IntRange): Command.SetAlarm? {
        var t = " " + text.replace(Regex("(?<=.)\\btomorrow morning$"), "in the morning tomorrow").replace(Regex("(?<= )every week day"), "every weekday")
        var days = emptySet<DayOfWeek>()
        var only: DayOfWeek? = null
        val repeats = every.find(t)
        if (repeats != null) {
            val said = repeats.groupValues.drop(1).first { it.isNotEmpty() }
            days = when (said) {
                "day", "daily", "morning", "night", "evening" -> DayOfWeek.entries.toSet()
                "weekday", "weekdays", "week days", "school days", "monday to friday" -> WEEKDAYS
                "weekend", "weekends" -> WEEKEND
                else -> names.filterKeys { it in said }.values.toSet()
            }
            t = t.replaceRange(repeats.range, "") + if (said in setOf("morning", "evening", "night")) " in the $said".replace("the night", "the evening") else ""
        } else one.find(t)?.let { m ->
            only = names.getValue(m.groupValues[1])
            t = t.replaceRange(m.range, "").replace(Regex("^(?: for)? morning|(?<!the) morning$"), " in the morning")
        }
        t = t.trim().removePrefix("for ").removePrefix("at ").trim().replace(Regex("^(in the (?:morning|afternoon|evening)) (?:at )?(.+)$"), "$2 $1")
        val day = only
        if (day != null || days.isNotEmpty()) {
            // Only the time of day matters here, so work it out as if it were tomorrow and nothing has passed yet.
            if ("tomorrow" in t || t.startsWith("in ")) return null
            val clock = Numbers.parseWhen("tomorrow at $t", now, mornings)?.toLocalTime() ?: return null
            if (day == null) return Command.SetAlarm(now.toLocalDate().atTime(clock), days)
            val date = now.toLocalDate().with(TemporalAdjusters.nextOrSame(day)).atTime(clock)
            return Command.SetAlarm(if (date > now) date else date.plusWeeks(1))
        }
        val at = Numbers.parseWhen(t, now, mornings) ?: return null
        // Alarms go by the minute. Early would be cheating them of sleep.
        return Command.SetAlarm((if (at.second > 0 || at.nano > 0) at.plusMinutes(1) else at).withSecond(0).withNano(0))
    }
}
