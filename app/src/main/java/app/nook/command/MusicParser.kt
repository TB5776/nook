package app.nook.command

import app.nook.music.MusicRequest

/** "Play" and everything around it. Runs after the plain controls, such as "play" and "play the next song". */
internal object MusicParser {
    private fun re(pattern: String) = Regex("^(?:$pattern)$")

    private val whatsPlaying = re("what(?:'s| is)(?: this| that)?(?: currently)? (?:playing|on)(?: now| right now)?|(?:what(?:'s| is)|name) (?:this|that) (?:song|track|tune|music|station)(?: called)?|what (?:song|track|station) is (?:this|that|it|playing|on)|who(?:'s| is) (?:this|that|singing|singing this|playing)(?: by)?|who (?:sings|sang|made) (?:this|that)(?: song)?|who(?:'s| is) (?:this|that) (?:song )?by|what's this (?:song )?called")
    private val show = re("(?:show|open|bring up|put up|see)(?: me)?(?: the| my)? (?:lyrics|words|now playing|what's playing|player|song|music|queue)(?: (?:to|for|of) (?:this|that|the|it)(?: song)?)?|(?:now playing|lyrics)|what are the (?:lyrics|words)(?: to this| to this song)?")
    private val near = re("(?:show|find|list|get|give|tell)?(?: me)?(?: some| the| all| any)? ?(?:local|nearby|near by) (?:radio )?(?:stations?|radio)|(?:show|find|list|get|give)?(?: me)?(?: some| the| all| any)? ?(?:radio )?stations?(?: that are)? (?:near|around|close to) (?:me|here|us)|(?:what|which)(?: radio)? stations are (?:there|near|nearby|around)(?: me| here| near me)?|(?:show|list)(?: me)?(?: the| some| all)? ?(?:radio )?stations")
    private val anyRadio = re("(?:play|turn on|switch on|put on|start|listen to)(?: the| some)? radio|(?:turn|switch|put) the radio on|radio|radio on")
    private val ordinals = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
    private val pick = re("(?:play |put on |choose |pick )?(?:the )?(${ordinals.joinToString("|")}) (?:one|station|option)|(?:play |put on |choose |pick )?(?:station |option )?number ([a-z0-9]+)|play station ([a-z0-9]+)")

    private val play = Regex("^(?:play|put on|listen to|i want to (?:hear|listen to)|i'd like to (?:hear|listen to)|let's (?:hear|listen to)|tune (?:in )?to|start playing|stick on)(?: me| us)? (.+)$")
    private val onApp = Regex("^(.+) (?:on|in|from|using|with) ((?:amazon|youtube|you tube|apple|google play) music|you ?tube|spotify|deezer|tidal|soundcloud|sound cloud|amazon)$")
    /** "That song from the Barbie film" has to be worked out first, which is Gemini's job. */
    private val described = re("(?:that|the|this) (?:.+ )?(?:song|track|tune|one)(?! (?:called|named)\\b) .+")
    private val numbers = "\\d+|one|two|three|four|five|six|seven|eight|nine|ten"
    /** "Radio 2" and "Capital FM", but not "Radio Ga Ga". */
    private val station = re("bbc .+|(?:absolute |virgin )?radio (?:$numbers)(?: .*)?|.+ (?:fm|f m|radio|radio station|station)|(?:absolute|virgin|times|talk|smooth) radio.*|(?:radio )?(?:lbc|talksport)")

    private const val SERVICE = "(?:music|streaming|song|music streaming) (?:app|service|player|provider)"
    private val setDefault = listOf(
        re("(?:set|make|change|switch)(?: my| the)? (?:default $SERVICE|$SERVICE|default music|default)(?: to| as| be)? (.+)"),
        re("(?:set|make|use|have) (.+?) (?:as |be |to )?(?:my |the )(?:default(?: music| $SERVICE)?|$SERVICE)"),
        re("(?:always |from now on )?use (.+?) (?:for|to play)(?: all)?(?: my| the)? (?:music|songs)(?: from now on| by default)?"),
        re("always play (?:my )?(?:music|songs) (?:on|with|from|in|using) (.+)"),
    )

    fun parse(t: String): Command? {
        setDefault.firstNotNullOfOrNull { it.matchEntire(t) }?.let { return Command.SetMusicApp(it.groupValues[1]) }
        if (whatsPlaying.matches(t)) return Command.WhatsPlaying
        if (show.matches(t)) return Command.ShowPlayer
        if (near.matches(t)) return Command.NearbyStations
        if (anyRadio.matches(t)) return Command.PlayStation(null)
        pick.matchEntire(t)?.let { m ->
            val n = ordinals.indexOf(m.groupValues[1]).takeIf { it >= 0 }?.plus(1) ?: Numbers.parseInt(m.groupValues[2].ifEmpty { m.groupValues[3] })
            if (n != null) return Command.PickStation(n)
        }
        var what = (play.matchEntire(t) ?: return null).groupValues[1]
        var app: String? = null
        onApp.matchEntire(what)?.let { what = it.groupValues[1]; app = it.groupValues[2] }
        if (app == null && station.matches(what)) return Command.PlayStation(what.removePrefix("the ").replace(" f m", " fm").removeSuffix(" station"))
        if (described.matches(what)) return null
        return Command.PlayMusic(request(what), app)
    }

    private val filler = Regex("^(?:(?:the |a )?(?:song|track|tune) (?:called )?|(?:some|a bit of|a little|any) )")
    private val byArtist = re("(?:some |any |all )?(?:(?:the )?(?:songs?|music|tracks?|stuff|tunes|hits)|something|anything|everything)(?: by| from) (.+)")
    private val titleBy = re("(.+?) by (.+)")

    /** Apps find more with the title and artist told apart. */
    internal fun request(what: String): MusicRequest {
        byArtist.matchEntire(what)?.let { return MusicRequest(artist = it.groupValues[1]) }
        val plain = what.replace(filler, "")
        // "Stand by Me" is a title, so only split when both sides could be names.
        titleBy.matchEntire(plain)?.let { m ->
            val (title, artist) = m.destructured
            if (title !in setOf("stand", "side", "step", "day", "passing", "baby", "little", "one") && artist != "me") return MusicRequest(title, artist)
        }
        return MusicRequest(query = plain)
    }
}
