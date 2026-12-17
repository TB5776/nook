package app.nook

import app.nook.command.Command.*
import app.nook.command.CommandParser
import app.nook.command.MediaAction
import app.nook.music.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class MusicTest {
    private fun parse(s: String) = CommandParser.parse(s, LocalDateTime.of(2026, 12, 12, 15, 0))

    @Test fun understandsRequests() {
        mapOf(
            "play Bohemian Rhapsody" to PlayMusic(MusicRequest(query = "bohemian rhapsody"), null),
            "Play Bohemian Rhapsody by Queen." to PlayMusic(MusicRequest("bohemian rhapsody", "queen"), null),
            "play some jazz" to PlayMusic(MusicRequest(query = "jazz"), null),
            "play songs by Adele on Spotify" to PlayMusic(MusicRequest(artist = "adele"), "spotify"),
            "play Stand by Me" to PlayMusic(MusicRequest(query = "stand by me"), null),
            "play Radio Ga Ga" to PlayMusic(MusicRequest(query = "radio ga ga"), null),
            "play Bad Guy on YouTube Music" to PlayMusic(MusicRequest(query = "bad guy"), "youtube music"),
            "play the song called Hello" to PlayMusic(MusicRequest(query = "hello"), null),
            "set my default music app to Spotify" to SetMusicApp("spotify"),
            "Change my default streaming service to Amazon Music." to SetMusicApp("amazon music"),
            "set the default to YouTube Music" to SetMusicApp("youtube music"),
            "make Spotify my default music app" to SetMusicApp("spotify"),
            "make Spotify the default" to SetMusicApp("spotify"),
            "use Amazon Music for music" to SetMusicApp("amazon music"),
            "always play music on Spotify" to SetMusicApp("spotify"),
            "play Capital FM" to PlayStation("capital fm"),
            "Play BBC Radio Two." to PlayStation("bbc radio two"),
            "play radio 1" to PlayStation("radio 1"),
            "put on Heart radio" to PlayStation("heart radio"),
            "play the radio" to PlayStation(null),
            "turn the radio on" to PlayStation(null),
            "show me stations near me" to NearbyStations,
            "show me radio stations near me" to NearbyStations,
            "play the first one" to PickStation(1),
            "play number three" to PickStation(3),
            "what's playing" to WhatsPlaying,
            "what song is this" to WhatsPlaying,
            "who sings this" to WhatsPlaying,
            "show me the lyrics" to ShowPlayer,
            "play" to Media(MediaAction.PLAY),
            "play the music" to Media(MediaAction.PLAY),
            "play the next song" to Media(MediaAction.NEXT),
            "stop the radio" to Media(MediaAction.PAUSE),
        ).forEach { (said, want) -> assertEquals(said, want, parse(said)) }
        listOf("make chrome my default browser", "what is the default music app on android", "who is this guy on the news", "what is playing the piano good for", "what's the best radio station ever", "who is the king",
            "can you play that Dua Lipa song from the Barbie movie", "play the song that goes we will rock you").forEach { assertNull(it, parse(it)) }
    }

    @Test fun findsTheRightStation() {
        assertEquals(listOf("bbc radio 2", "bbc radio two"), Stations.spellings("bbc radio two"))
        assertTrue("heart" in Stations.spellings("heart radio"))
        val found = Stations.parse("""[{"name":"BBC Radio 1Xtra","url_resolved":"http://a"},{"name":"BBC Radio 1 Dance","url_resolved":"http://b"},{"name":"BBC Radio 1 (320k)","url_resolved":"http://c"},{"name":"Broken","url_resolved":""}]""")
        assertEquals(3, found.size)
        assertEquals("http://c", Stations.rank(found, "radio 1").first().url)
        val capital = Stations.parse("""[{"name":"Capital FM London","url":"http://l"},{"name":"Capital FM (Birmingham)","url":"http://b"},{"name":"Capital FM HD (720p)","url":"http://tv"}]""")
        assertEquals(listOf("http://l", "http://b"), Stations.rank(capital, "capital fm").map { it.url })
        assertEquals("http://b", Stations.rank(capital, "capital fm", "Birmingham").first().url)
        assertEquals("CAPITAL", Stations.parse("""[{"name":" CAPITAL - The UK's No.1 Hit Music Station","url":"http://a","favicon":"null"}]""").single().name)
    }

    @Test fun pressesTheRightButton() {
        assertEquals(2, TopResult.choose(listOf("Show song results", "Shuffle play", "Start mix", "Action menu")))
        assertEquals(1, TopResult.choose(listOf("Action menu", "Play Blinding Lights", "Save to playlist")))
        assertEquals(0, TopResult.choose(listOf("Play", "Action menu")))
        assertTrue(TopResult.sameWords("The Weeknd blinding lights", "blinding lights the weeknd"))
        assertFalse(TopResult.sameWords("adele", "jazz"))
        assertNull(TopResult.choose(listOf("Show featured playlist results", "Playlist options", "Action menu")))
    }

    @Test fun fallsBackWhenTheDefaultIsGone() {
        val apps = listOf(MusicApp("a", "Amazon Music"), MusicApp("s", "Spotify"))
        assertEquals("s", MusicApps.default(apps, "s")?.packageName)
        assertEquals("a", MusicApps.default(apps, "")?.packageName)
        assertEquals("a", MusicApps.default(apps, "uninstalled")?.packageName)
        assertNull(MusicApps.default(emptyList(), "s"))
    }

    @Test fun readsTimedLyrics() {
        val lines = Lyrics.parse("[ar:Someone]\n[00:01.50] First\n[00:04.00][01:10.5] Chorus\n[00:06.123]")
        assertEquals(listOf(1_500L to "First", 4_000L to "Chorus", 6_123L to "", 70_500L to "Chorus"), lines.map { it.at to it.text })
        assertEquals(-1, Lyrics.current(lines, 1_000))
        assertEquals(1, Lyrics.current(lines, 5_000))
    }

    @Test fun onlyTrustsTimingsForTheSameRecording() {
        val found = JSONArray("""[{"duration":300,"syncedLyrics":"[00:01.00] long cut","plainLyrics":"plain"},{"duration":202,"syncedLyrics":"[00:01.00] right","plainLyrics":"plain"}]""")
        assertEquals("right", Lyrics.choose(found, 200).single().text)
        assertEquals(LyricLine(null, "plain"), Lyrics.choose(found, 100).single())
        assertTrue(Lyrics.choose(JSONArray(), 100).isEmpty())
    }

    @Test fun tidiesVideoTitles() {
        assertEquals("Bad Guy", Lyrics.cleanTitle("Bad Guy (Official Music Video)"))
        assertEquals("Come Together", Lyrics.cleanTitle("Come Together - Remastered 2009"))
        assertEquals("Stay", Lyrics.cleanTitle("Stay (feat. Justin Bieber)"))
        assertEquals("(I Can't Get No) Satisfaction", Lyrics.cleanTitle("(I Can't Get No) Satisfaction"))
        assertEquals("Queen", Lyrics.cleanArtist("Queen - Topic"))
    }

    private val lyricsfile = """
        version: '1.0'
        metadata:
          title: golden hour
          artist: JVKE
          duration_ms: 209000
        lines:
        - text: It was just two lovers
          start_ms: 15250
          end_ms: 16217
          words:
          - text: 'It '
            start_ms: 15250
          - text: 'was '
            start_ms: 15482
          - text: lovers
            start_ms: 16034
        - text: "Sittin\x27 in the car"
          start_ms: 17200
          end_ms: 18630
          words:
          - text: 'Sittin'' '
            start_ms: 17200
          - text: "in the car"
            start_ms: 17382
        plain: |-
          It was just two lovers
          - text: not a line
            start_ms: 1
    """.trimIndent()

    @Test fun `reads each word's timing from LRCLIB's lyricsfile`() {
        val lines = Lyrics.words(lyricsfile)
        assertEquals(2, lines.size)
        assertEquals(LyricLine(15250, "It was just two lovers", listOf(LyricWord(15250, "It "), LyricWord(15482, "was "), LyricWord(16034, "lovers")), 16217), lines[0])
        assertEquals("Sittin' in the car", lines[1].text)
        assertEquals(listOf("Sittin' ", "in the car"), lines[1].words.map { it.text })
        assertEquals(18630L, lines[1].end)
    }

    @Test fun `prefers a copy with each word timed, then one with each line timed`() {
        fun copy(duration: Double, synced: String?, file: String? = null) = org.json.JSONObject().put("duration", duration)
            .put("syncedLyrics", synced ?: org.json.JSONObject.NULL).put("plainLyrics", "plain")
            .put("hasWordSync", file != null).put("lyricsfile", file ?: org.json.JSONObject.NULL)
        val lineOnly = copy(209.0, "[00:15.25] It was just two lovers")
        val wordTimed = copy(210.0, "[00:15.25] It was just two lovers", lyricsfile)
        assertEquals(3, Lyrics.choose(listOf(lineOnly, wordTimed), 209)!!.first().words.size)
        assertTrue(Lyrics.choose(listOf(lineOnly), 209)!!.first().words.isEmpty())
        // A copy of a different recording is never used for its timings.
        assertNull(Lyrics.choose(listOf(copy(250.0, "[00:15.25] x", lyricsfile)), 209))
    }

    @Test fun `reads YAML's quoted values`() {
        assertEquals("I've ", Lyrics.scalar("'I''ve '"))
        assertEquals("plain words", Lyrics.scalar("plain words"))
        assertEquals("say \"hi\"\n", Lyrics.scalar("\"say \\\"hi\\\"\\n\""))
    }

    @Test fun `reads Lrcmux's word timings, only for the same recording`() {
        val answer = org.json.JSONObject("""{"track":{"duration":354},"meta":{"level":"word"},"lines":[
            {"text":"Is this just fantasy?","start":4080,"end":5867,"words":[{"text":"Is ","start":4080,"end":4280},{"text":"fantasy?","start":5105,"end":5867}]}]}""")
        val lines = Lyrics.lrcmuxLines(answer, 355)!!
        assertEquals(LyricLine(4080, "Is this just fantasy?", listOf(LyricWord(4080, "Is "), LyricWord(5105, "fantasy?")), 5867), lines.single())
        assertNull(Lyrics.lrcmuxLines(answer, 300))
        assertNull(Lyrics.lrcmuxLines(answer.put("meta", org.json.JSONObject().put("level", "line")), 355))
    }
}
