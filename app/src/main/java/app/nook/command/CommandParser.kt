package app.nook.command

import java.time.LocalDateTime

/**
 * Turns a transcript into a [Command], or null when it is open-ended and should go to Gemini.
 *
 * Patterns must match the whole sentence. That way "how long should a timer for eggs be" is a question
 * for Gemini and not a request to set a timer.
 */
object CommandParser {
    private val leadIn = Regex("^(?:(?:hey |ok |okay )?nook |please |can you |could you |would you |will you )+")
    private val leadOut = Regex("(?: please| for me| now| thanks| thank you)+$")

    fun normalise(raw: String): String = raw.lowercase()
        .replace('’', '\'')
        .replace("%", " percent")
        .replace(Regex("[^a-z0-9':& ]"), " ")
        .replace(Regex("\\s+"), " ").trim()
        .replace(leadIn, "").replace(leadOut, "").trim()
        .replace(Regex("\\b(?:pastor|past a|pasture|pastar)(?= timer)"), "pasta")

    fun parse(raw: String, now: LocalDateTime): Command? {
        val t = normalise(raw)
        if (t.isEmpty()) return null
        val heard = match(t, now)
        if (heard != null && heard != Command.ReminderNeedsTime && heard != Command.AlarmNeedsTime) return heard
        return repaired(t).takeIf { it != t }?.let { match(it, now) } ?: heard
    }

    private fun match(t: String, now: LocalDateTime) =
        simple(t) ?: timer(t) ?: AlarmParser.parse(t, now) ?: reminder(t, now) ?: volume(t) ?: weather(t) ?: camera(t) ?: certain(t) ?: MusicParser.parse(t) ?: openApp(t) ?: HomeParser.parse(t) ?: perhapsCamera(t)

    private fun certain(t: String) = HomeParser.parse(t)?.takeUnless { it is Command.Home && !it.certain }

    /**
     * Common mis-hearings of command words. Only tried when the sentence means nothing as it stands, and only
     * kept if the result is a command, so it can't mangle a question on its way to Gemini.
     */
    private val mishearings = listOf(
        Regex("^(?:sid|said|sit|sat|sent|send|center|sets?) (?=(?:of |a |an |the |my |volume))") to "set ",
        Regex("^set of ") to "set a ",
        Regex("^(?:cause|paws|pours|pose|pores|paul's) (?=the |my |this |it)") to "pause ",
        Regex("^(?:handsl|handsel|council|counsel|cancelled|cancer|castle) ") to "cancel ",
        Regex("^(turn|switch) of (?=the |my |all |every)") to "$1 off ",
        Regex("\\btime (?:or|her|now|are|a|of|off)\\b") to "timer",
        Regex("\\b(?:and|in|on) alarm\\b") to "an alarm",
        Regex("\\b(?:harf|harve|huff|halve) past\\b") to "half past",
        Regex("\\b(?:had|and) (?=half past|quarter)") to "at ",
        Regex("\\b(?:and|at) for$") to "at four",
        Regex("\\b(?:and|at) to$") to "at two",
        Regex("\\band (?=(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|\\d{1,2})$)") to "at ",
    )

    private fun repaired(t: String) = mishearings.fold(t) { text, (wrong, right) -> text.replace(wrong, right) }

    private fun re(pattern: String) = Regex("^(?:$pattern)$")

    private val fixed: List<Pair<Regex, Command>> = listOf(
        re("stop|stop it|be quiet|quiet|shut up|never mind|nevermind|cancel|dismiss|that's enough|enough") to Command.Stop,
        re("no|nope|no thanks|nah|nothing|nothing else|thanks|thank you|that's all|that's it|that is all|i'm good|i'm done|we're done|bye|goodbye|bye bye") to Command.Done,
        re("good ?night|night night|i'm going to (?:bed|sleep)|(?:you can )?go to sleep|(?:go to |turn on )?sleep mode|sleep|(?:it's )?(?:bedtime|time for bed)") to Command.GoodNight,
        re("good morning|i'm (?:up|awake)|wake up") to Command.GoodMorning,
        re("(?:(?:turn|switch) on |start )?(?:the )?night (?:mode|clock)(?: on)?|(?:turn|switch) (?:the )?night (?:mode|clock) on") to Command.NightMode(true),
        re("(?:turn|switch) off (?:the )?night (?:mode|clock)|(?:turn |switch )?(?:the )?night (?:mode|clock) off|(?:stop|exit|end) night mode") to Command.NightMode(false),
        re("what time is it|what's the time|what is the time|what's the time is it|tell me the time|the time|time") to Command.TellTime,
        re("what's the date|what is the date|what's today's date|what is today's date|what day is it|what's the date today|what day is it today|what date is it") to Command.TellDate,
        re("pause|pause (?:the |this |my )?(?:music|song|track|video|playback|radio)|stop (?:the |this |my )?(?:music|song|track|video|playback|radio)|stop playing") to Command.Media(MediaAction.PAUSE),
        re("play|resume|unpause|carry on|keep playing|continue playing|(?:play|resume|continue) (?:the |my )?(?:music|song|track|video|playback)") to Command.Media(MediaAction.PLAY),
        re("skip|next|skip (?:this|it)|(?:skip |play |next )(?:to )?(?:the |this )?(?:next )?(?:song|track|one)|skip this (?:song|track|one)") to Command.Media(MediaAction.NEXT),
        re("previous|go back|last song|(?:play |go to )?(?:the )?previous (?:song|track|one)|go back a (?:song|track)") to Command.Media(MediaAction.PREVIOUS),
        re("mute (?:the |your )?(?:mic|mike|microphone)|stop listening|turn off (?:the |your )?(?:mic|mike|microphone)") to Command.MuteMic,
    )

    private fun simple(t: String) = fixed.firstOrNull { it.first.matches(t) }?.second

    // --- Timers ---

    private const val TIMER = "(?:timer|time her|timers)"
    private val timerFor = re("(?:set|start|make|create|give me|put on|begin)? ?(?:a |an |another |the )?(?:new )?(?:(.+) )?$TIMER (?:for |of |to )(.+)")
    private val timerLengthFirst = re("(?:(?:set|start|make|create|give me|put on|begin) )?(?:a |an |another )?(.+?) $TIMER(?: (?:for|called|named) (?:the |my )?(.+))?")
    private val cancelTimer = re("(?:cancel|stop|delete|clear|end|turn off|remove) (all )?(?:of )?(?:the |my |that )?(?:(.+) )?$TIMER")
    private val pauseTimer = re("(pause|hold|freeze|resume|unpause|continue|restart) (?:the |my |that )?(?:(.+) )?$TIMER")
    private val timerStatus = re("how (?:long|much time|much longer|much)(?: time)?(?: is| have i got| do i have|'s)? ?(?:left|remaining)?(?: is)?(?: there)?(?: left| remaining)? ?(?:on|for) (?:the |my )?(?:.+ )?$TIMER|how (?:long|much time)(?: is)? left|(?:check|show) (?:the |my )?$TIMER|what (?:timers|timer) (?:do i have|are set|are running)")

    private fun timer(t: String): Command? {
        if (timerStatus.matches(t)) return Command.TimerStatus
        pauseTimer.matchEntire(t)?.let { return Command.PauseTimer(it.groupValues[2].ifEmpty { null }, it.groupValues[1] in setOf("pause", "hold", "freeze")) }
        cancelTimer.matchEntire(t)?.let { m ->
            val label = m.groupValues[2].ifEmpty { null }
            val all = m.groupValues[1].isNotEmpty() || (label == null && t.endsWith("timers"))
            return Command.CancelTimer(if (all || label == "all") null else label, all || label == "all")
        }
        timerFor.matchEntire(t)?.let { m ->
            val label = m.groupValues[1].ifEmpty { null }
            // "sid a timer": a misheard verb, not a name.
            if (label != null && label.split(' ').any { it in setOf("a", "an", "the", "of") }) return null
            val tail = m.groupValues[2]
            Numbers.parseDuration(tail)?.let { return Command.SetTimer(it, label) }
            // "timer for ten minutes for the pasta"
            Regex("(.+?) (?:for|called|named) (?:the |my )?(.+)").matchEntire(tail)?.let { x ->
                Numbers.parseDuration(x.groupValues[1])?.let { return Command.SetTimer(it, x.groupValues[2]) }
            }
        }
        timerLengthFirst.matchEntire(t)?.let { m ->
            val words = m.groupValues[1].split(' ')
            val label = m.groupValues[2].ifEmpty { null }
            // "ten minute pasta timer": the length is the longest prefix that parses, the rest is the label.
            for (n in words.size downTo 1) {
                val length = Numbers.parseDuration(words.take(n).joinToString(" "))
                    // The leading "a/an" in "an hour timer" was eaten by the pattern above.
                    ?: Numbers.parseDuration("an " + words.take(n).joinToString(" "))
                    ?: continue
                return Command.SetTimer(length, label ?: words.drop(n).joinToString(" ").ifEmpty { null })
            }
        }
        return null
    }

    // --- Reminders ---

    private val remind = Regex("^(?:remind me|set a reminder|set reminder|add a reminder|create a reminder|make a reminder)(?: (.+))?$")

    private fun reminder(t: String, now: LocalDateTime): Command? {
        if (re("(?:cancel|delete|clear|remove) (?:all )?(?:of )?(?:my |the )?reminders?").matches(t)) return Command.CancelReminders
        if (re("what(?:'s| are| is)? ?(?:my |the )?reminders?(?: do i have)?|(?:list|show|read) (?:me )?(?:my |the )?reminders").matches(t)) return Command.ListReminders
        val body = (remind.matchEntire(t) ?: return null).groupValues[1].removePrefix("for ")
        val words = body.split(' ')

        // "[at seven] to call mum"
        for (i in words.indices) {
            if (words[i] != "to" || i == 0 || i == words.lastIndex) continue
            val at = Numbers.parseWhen(words.take(i).joinToString(" "), now) ?: continue
            return Command.SetReminder(words.drop(i + 1).joinToString(" "), at)
        }
        // "to call mum [at seven]": earliest split whose tail is entirely a time, so the whole time phrase is used.
        val text = if (words.first() in setOf("to", "about")) words.drop(1) else words
        for (i in 1 until text.size) {
            if (text[i] !in setOf("in", "at", "tomorrow", "tonight")) continue
            val at = Numbers.parseWhen(text.drop(i).joinToString(" "), now) ?: continue
            return Command.SetReminder(text.take(i).joinToString(" "), at)
        }
        return Command.ReminderNeedsTime
    }

    // --- Volume ---

    private val volumeSet = re("(?:(?:set|turn|put) )?(?:the )?volume(?: up| down)?(?: to| at)? (.+?)( percent)?")

    private fun volume(t: String): Command? {
        if (re("(?:turn )?(?:the )?volume up|turn (?:it|that|the volume|the music) up|turn up the (?:volume|music)|louder|make it louder|increase (?:the )?volume").matches(t)) return Command.VolumeStep(true)
        if (re("(?:turn )?(?:the )?volume down|turn (?:it|that|the volume|the music) down|turn down the (?:volume|music)|quieter|softer|make it quieter|lower (?:the )?volume|decrease (?:the )?volume").matches(t)) return Command.VolumeStep(false)
        val m = volumeSet.matchEntire(t) ?: return null
        when (m.groupValues[1]) {
            "max", "maximum", "full" -> return Command.VolumeSet(100)
            "half" -> return Command.VolumeSet(50)
        }
        val n = Numbers.parseInt(m.groupValues[1]) ?: return null
        // Like Alexa, a bare "volume five" is on a ten-point scale.
        val percent = if (m.groupValues[2].isEmpty() && n <= 10) n * 10 else n
        return Command.VolumeSet(percent.coerceAtMost(100))
    }

    // --- Weather ---

    private val weatherRe = re("(?:what's|what is|how's|how is|what will|what'll|tell me)?(?: the)? ?(?:weather|forecast)(?: like| going to be like| be| be like)*(?: outside)?( today| tomorrow)?|is it (?:going to rain|raining)( today| tomorrow)?|will it rain( today| tomorrow)?|what's the weather (?:going to be )?like( today| tomorrow)?")

    private fun weather(t: String) =
        if (weatherRe.matches(t)) Command.TellWeather(tomorrow = t.endsWith("tomorrow")) else null

    // --- Cameras ---

    private val atTheDoor = re("(?:who(?:'s| is| was)(?: that)?|what's|(?:is|was) (?:there )?(?:anyone|anybody|someone|somebody)) (?:at|outside) (?:the |my )?(?:front )?door|show (?:me )?who(?:'s| is) at the (?:front )?door|answer the (?:front )?door(?:bell)?")
    private val see = re("(?:show|open|pull up|bring up|watch|see|view|check|display|put on|turn on|switch on|let me see|can i see|look at)(?: me| us)? (?:the |my |our )*((?:.+ )?(?:camera|cam|doorbell))s?(?: feed| stream| video| live)?")
    private val hide = re("(?:close|hide|stop|exit|turn off|switch off|get rid of) (?:the |my |our )*(?:.+ )?(?:camera|cam|doorbell)s?(?: feed| stream| video)?")
    private val perhaps = re("(?:show|let me see|can i see)(?: me| us)? (?:the |my |our )?(.+)")

    private fun camera(t: String): Command? {
        if (atTheDoor.matches(t)) return Command.ShowCamera(null)
        if (hide.matches(t)) return Command.HideCamera
        return see.matchEntire(t)?.let { m -> Command.ShowCamera(m.groupValues[1].takeIf { it !in setOf("camera", "cam", "doorbell") }) }
    }

    /** "Show me the garden." */
    private fun perhapsCamera(t: String) = perhaps.matchEntire(t)?.let { Command.ShowCamera(it.groupValues[1], certain = false) }

    private fun openApp(t: String) =
        re("(?:open|launch)(?: up)? (?:the )?(.+?)(?: app)?").matchEntire(t)?.let { Command.OpenApp(it.groupValues[1]) }
}
