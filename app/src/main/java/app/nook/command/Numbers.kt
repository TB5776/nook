package app.nook.command

import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

/** Parsers for spoken numbers, lengths of time and clock times. All expect lower-case words. */
object Numbers {
    private val units = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { it.value to it.index }
    private val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        .withIndex().associate { it.value to (it.index + 2) * 10 }

    /** "twenty five" → 25, "a hundred and ten" → 110, "45" → 45. Null if any word is not part of a number. */
    fun parseInt(text: String): Int? {
        val words = text.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        words.singleOrNull()?.toIntOrNull()?.let { return it.takeIf { n -> n in 0..9999 } }

        val hundred = words.indexOf("hundred")
        if (hundred >= 0) {
            val count = when (hundred) {
                0 -> 1
                1 -> if (words[0] == "a") 1 else units[words[0]]?.takeIf { it in 1..9 }
                else -> null
            } ?: return null
            val rest = words.drop(hundred + 1).let { if (it.firstOrNull() == "and") it.drop(1) else it }
            if (rest.isEmpty()) return if (words.last() == "and") null else count * 100
            return underHundred(rest)?.let { count * 100 + it }
        }
        return underHundred(words)
    }

    private fun underHundred(words: List<String>): Int? = when (words.size) {
        1 -> units[words[0]] ?: tens[words[0]]
        2 -> tens[words[0]]?.let { t -> units[words[1]]?.takeIf { it in 1..9 }?.let { t + it } }
        else -> null
    }

    private val unitSeconds = mapOf(
        "second" to 1L, "seconds" to 1L, "minute" to 60L, "minutes" to 60L, "hour" to 3600L, "hours" to 3600L,
    )

    /** "an hour and a half", "one hour thirty minutes", "half an hour", "two and a half minutes". */
    fun parseDuration(text: String): Duration? {
        var words = text.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        var total = 0L
        while (words.isNotEmpty()) {
            if (total > 0 && words.first() == "and") words = words.drop(1)
            val at = words.indexOfFirst { it in unitSeconds }
            if (at <= 0) return null
            val unit = unitSeconds.getValue(words[at])
            total += seconds(words.take(at), unit) ?: return null
            words = words.drop(at + 1)
            if (words.take(3) == listOf("and", "a", "half")) {
                total += unit / 2
                words = words.drop(3)
            }
        }
        return if (total in 1..24 * 3600) Duration.ofSeconds(total) else null
    }

    private fun seconds(amount: List<String>, unit: Long): Long? {
        val phrase = amount.joinToString(" ")
        when (phrase) {
            "a", "an" -> return unit
            "half a", "half an", "half" -> return unit / 2
            "a quarter of an", "quarter of an" -> return unit / 4
            "three quarters of an" -> return unit * 3 / 4
            "a couple of" -> return unit * 2
        }
        if (phrase.endsWith(" and a half")) {
            return parseInt(phrase.removeSuffix(" and a half"))?.let { it * unit + unit / 2 }
        }
        return parseInt(phrase)?.let { it * unit }
    }

    private enum class Half { AM, PM }

    private val halfSuffixes = listOf(
        " in the morning" to Half.AM, " this morning" to Half.AM, " a m" to Half.AM, " am" to Half.AM,
        " in the afternoon" to Half.PM, " this afternoon" to Half.PM, " in the evening" to Half.PM,
        " this evening" to Half.PM, " at night" to Half.PM, " tonight" to Half.PM, " p m" to Half.PM, " pm" to Half.PM,
    )

    /**
     * A moment in the future: "in ten minutes", "at half past seven", "tomorrow at nine", "seven p m tomorrow".
     * With no am/pm, today means the next time the clock shows that; tomorrow means a waking hour.
     * Hours in [mornings] mean the morning either way, which is what people mean by an alarm.
     */
    fun parseWhen(text: String, now: LocalDateTime, mornings: IntRange = IntRange.EMPTY): LocalDateTime? {
        var t = " " + text.trim()
        if (t.startsWith(" in ")) return parseDuration(t.removePrefix(" in "))?.let { now.plus(it) }

        var tomorrow = false
        var half: Half? = null
        // Day and half-of-day words can come in either order, before or after the clock time.
        if (t.startsWith(" tomorrow")) { tomorrow = true; t = t.removePrefix(" tomorrow") }
        for ((lead, h) in listOf(" morning" to Half.AM, " afternoon" to Half.PM, " evening" to Half.PM, " night" to Half.PM)) {
            if (tomorrow && t.startsWith(lead)) { half = h; t = t.removePrefix(lead) }
        }
        if (t.startsWith(" tonight ")) { half = Half.PM; t = t.removePrefix(" tonight") }
        repeat(2) {
            if (t.endsWith(" tomorrow")) { tomorrow = true; t = t.removeSuffix(" tomorrow") }
            halfSuffixes.firstOrNull { t.endsWith(it.first) }?.let { (s, h) -> half = h; t = t.removeSuffix(s) }
        }
        t = t.trim().removePrefix("at ").trim()

        val today = now.toLocalDate()
        val day = if (tomorrow) today.plusDays(1) else today
        when (t) {
            "noon", "midday" -> return day.atTime(12, 0).let { if (it > now) it else it.plusDays(1) }
            // "Midnight" is the end of the day being talked about.
            "midnight" -> return day.plusDays(1).atStartOfDay()
        }
        val (hour, minute) = parseClock(t) ?: return null

        if (hour > 12 || hour == 0) {
            return day.atTime(hour, minute).let { if (it > now) it else it.plusDays(1) }
        }
        val am = LocalTime.of(hour % 12, minute)
        val pm = am.plusHours(12)
        if (half == null && hour in mornings) half = Half.AM
        half?.let { h ->
            // "Twelve at night" is midnight, not midday.
            if (hour == 12 && h == Half.PM && (text.endsWith("night"))) return day.plusDays(1).atTime(am)
            return day.atTime(if (h == Half.AM) am else pm).let { if (it > now) it else it.plusDays(1) }
        }
        if (tomorrow) return day.atTime(if (hour in 7..11) am else pm)
        return listOf(today.atTime(am), today.atTime(pm), today.plusDays(1).atTime(am)).first { it > now }
    }

    private fun parseClock(text: String): Pair<Int, Int>? {
        val t = text.removeSuffix(" o'clock").removeSuffix(" oclock").trim()
        Regex("(\\d{1,2}):(\\d{2})").matchEntire(t)?.let { m ->
            return clock(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        Regex("half (?:past )?(.+)").matchEntire(t)?.let { m -> return hourOf(m.groupValues[1])?.let { it to 30 } }
        Regex("(.+?)(?: minutes?)? (past|to) (.+)").matchEntire(t)?.let { m ->
            val (amount, side, hourText) = m.destructured
            val mins = if (amount == "quarter" || amount == "a quarter") 15 else parseInt(amount) ?: return null
            val hour = hourOf(hourText) ?: return null
            if (mins !in 1..59) return null
            return if (side == "past") hour to mins else (if (hour == 1) 12 else hour - 1) to 60 - mins
        }
        parseInt(t)?.let { n -> if (n in 0..23) return n to 0 }
        // "seven thirty", "seven oh five"
        val words = t.split(' ')
        for (split in 1 until words.size) {
            val hour = parseInt(words.take(split).joinToString(" ")) ?: continue
            val rest = words.drop(split)
            val minute = if (rest.first() == "oh" || rest.first() == "o") {
                parseInt(rest.drop(1).joinToString(" "))?.takeIf { it in 1..9 }
            } else {
                parseInt(rest.joinToString(" "))?.takeIf { it in 10..59 }
            } ?: continue
            return clock(hour, minute)
        }
        return null
    }

    private fun hourOf(text: String) = parseInt(text)?.takeIf { it in 1..12 }
    private fun clock(h: Int, m: Int) = if (h in 0..23 && m in 0..59) h to m else null
}
