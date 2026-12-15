package app.nook.command

import app.nook.home.Change
import app.nook.home.Kind
import app.nook.home.Shade

/** Understands requests about lights, heating and the like. Which device is meant gets worked out later. */
internal object HomeParser {
    private fun re(pattern: String) = Regex("^(?:$pattern)$")
    private val thing = Regex("\\b(?:${Kind.allWords.joinToString("|")})\\b")

    private val powerFirst = re("(?:turn|switch|put) (on|off) (.+)")
    private val powerLast = re("(?:turn|switch|put) (.+) (on|off)")
    private val bare = re("(.+) (on|off)")
    private val step = re("(brighten|dim|raise|lower|turn up|turn down|increase|decrease) (?:the brightness (?:of|on) )?(.+?)(?: a (?:bit|little))?")
    private val stepLast = re("(?:turn|make|put) (.+?) (up|down|brighter|dimmer|darker|warmer|cooler|hotter|colder|faster|slower|higher|lower)(?: a (?:bit|little))?")
    private val set = re("(?:set|turn|put|change|make|dim|brighten|raise|lower|turn up|turn down) (.+?)(?: brightness| speed| colour| color| temperature| volume)?(?: up| down)?(?: to| at) (.+)")
    private val paint = re("(?:make|turn|paint) (.+?) (${Shade.entries.flatMap { it.names }.sortedByDescending { it.length }.joinToString("|")})")
    private val status = re("(?:is|are) (.+) (?:on|off|still on|switched on|turned on|switched off|turned off)|what(?:'s| is) (.+) (?:set to|set at)|what(?:'s| is) the status of (.+)")
    private val temperature = re("(?:what's|what is|how's|how is)? ?the temperature(?: like)? (?:inside|indoors|in here|in the house|in (?:the |my )?(.+))|what temperature is it (?:inside|indoors|in here|in the house|in (?:the |my )?(.+))|how (?:warm|hot|cold) is it (?:inside|indoors|in here|in the house|in (?:the |my )?(.+))")
    private val elsewhere = setOf("music", "radio", "song", "volume", "sound", "timer", "alarm", "it", "that", "this", "mic", "microphone", "mode")

    fun parse(t: String): Command? {
        temperature.matchEntire(t)?.let { m -> return Command.HomeTemperature(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()) }
        // Without a word like "light", it's only for the home if something there has that name.
        val certain = thing.containsMatchIn(t)
        fun change(target: String, change: Change): Command? {
            val name = target.trim()
            return if (name.split(' ').any { it in elsewhere } || name.split(' ').size > 7) null else Command.Home(name, change, certain)
        }
        status.matchEntire(t)?.let { m ->
            val target = m.groupValues.drop(1).first { it.isNotEmpty() }
            return if (certain) Command.HomeStatus(target) else null
        }
        powerFirst.matchEntire(t)?.let { m -> return change(m.groupValues[2], Change.Power(m.groupValues[1] == "on")) }
        paint.matchEntire(t)?.let { m -> if (certain) return change(m.groupValues[1].removeSuffix(" to"), Change.Paint(Shade.called(m.groupValues[2])!!)) }
        set.matchEntire(t)?.let { m -> amount(m.groupValues[2])?.let { if (certain) return change(m.groupValues[1], it) } }
        powerLast.matchEntire(t)?.let { m -> return change(m.groupValues[1], Change.Power(m.groupValues[2] == "on")) }
        if (!certain) return null
        stepLast.matchEntire(t)?.let { m -> return change(m.groupValues[1], Change.Step(m.groupValues[2] in setOf("up", "brighter", "warmer", "hotter", "faster", "higher"))) }
        step.matchEntire(t)?.let { m -> return change(m.groupValues[2], Change.Step(m.groupValues[1] in setOf("brighten", "raise", "turn up", "increase"))) }
        bare.matchEntire(t)?.let { m -> if (m.groupValues[1].split(' ').last() in Kind.allWords) return change(m.groupValues[1], Change.Power(m.groupValues[2] == "on")) }
        return null
    }

    private fun amount(text: String): Change? {
        Shade.called(text)?.let { return Change.Paint(it) }
        when (text) {
            "full", "max", "maximum", "full brightness", "full power", "high" -> return Change.Level(100)
            "half", "half brightness", "medium" -> return Change.Level(50)
            "low", "minimum", "min" -> return Change.Level(20)
        }
        val degrees = Regex(" degrees?(?: celsius)?$").containsMatchIn(text)
        val percent = text.endsWith(" percent")
        var rest = text.replace(Regex(" (?:degrees?(?: celsius)?|percent)$"), "")
        var more = 0.0
        if (rest.endsWith(" and a half")) { more = 0.5; rest = rest.removeSuffix(" and a half") }
        // "20.5" loses its dot on the way here.
        Regex("(.+) (?:point )?(five|5)").matchEntire(rest)?.let { m -> if (" point " in rest || m.groupValues[1].toIntOrNull() != null) { more = 0.5; rest = m.groupValues[1] } }
        val n = (Numbers.parseInt(rest) ?: return null) + more
        return if (degrees) Change.Target(n) else if (percent) Change.Level(n.toInt().coerceAtMost(100)) else Change.Number(n)
    }
}
