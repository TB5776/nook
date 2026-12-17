package app.nook.music

import app.nook.data.Web
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

/** One word of a line, with when it starts being sung, in milliseconds. Its text keeps the space after it. */
data class LyricWord(val at: Long, val text: String)

/**
 * [at] is in milliseconds, or null when the words have no timings. [words] is filled in only when each word has its
 * own timing, and then [end] says when the last one finishes.
 */
data class LyricLine(val at: Long?, val text: String, val words: List<LyricWord> = emptyList(), val end: Long? = null)

/**
 * Words for the track that's playing, best first: LRCLIB's free database where someone has timed each word there,
 * then Lrcmux (api.lrcmux.dev, which gathers word timings from other services), then LRCLIB's line-by-line timings,
 * and failing all of those LRCLIB's plain words. Each word timed lets the line light up as it's sung.
 */
object Lyrics {
    private const val HOST = "https://lrclib.net/api"
    private const val LRCMUX = "https://api.lrcmux.dev/get"
    /** Timings made for a different recording drift, so only trust them for one about the same length. */
    private const val SAME_LENGTH_SECONDS = 4

    /** Empty if there are none. */
    @Throws(IOException::class)
    suspend fun find(title: String, artist: String, duration: Long): List<LyricLine> {
        val track = cleanTitle(title)
        val by = cleanArtist(artist)
        if (track.isEmpty() || by.isEmpty()) return emptyList()
        val query = "track_name=${Web.encode(track)}&artist_name=${Web.encode(by)}"
        val seconds = duration / 1000
        try {
            // The search lists every copy people have uploaded, and only some have each word timed, so look at all of
            // them. The exact match is only needed if the search turns up nothing for this recording.
            val found = JSONArray(Web.text("$HOST/search?$query")).let { a -> (0 until a.length()).map(a::getJSONObject) }
            wordTimed(found, seconds)?.let { return it }
            lrcmux(track, by, seconds)?.let { return it }
            lineTimed(found, seconds)?.let { return it }
            if (seconds > 0) try {
                val exact = JSONObject(Web.text("$HOST/get?$query&duration=$seconds"))
                choose(listOf(exact), seconds)?.let { return it }
            } catch (e: Web.HttpError) { if (e.code != 404) throw e }
            return found.firstNotNullOfOrNull { o -> read(o, timed = false).ifEmpty { null } }.orEmpty()
        } catch (e: JSONException) { throw IOException(e) }
    }

    /** The best timed lyrics among copies of about the same length: each word timed if any are, else each line. */
    internal fun choose(found: List<JSONObject>, seconds: Long): List<LyricLine>? = wordTimed(found, seconds) ?: lineTimed(found, seconds)

    private fun sameLength(found: List<JSONObject>, seconds: Long): List<JSONObject> {
        fun off(o: JSONObject) = abs(o.optDouble("duration", 0.0) - seconds)
        return found.filter { seconds > 0 && off(it) <= SAME_LENGTH_SECONDS }.sortedBy(::off)
    }

    private fun wordTimed(found: List<JSONObject>, seconds: Long): List<LyricLine>? {
        sameLength(found, seconds).filter { it.optBoolean("hasWordSync") && !it.isNull("lyricsfile") }.forEach { o ->
            words(o.optString("lyricsfile")).let { if (it.any { l -> l.words.isNotEmpty() }) return it }
        }
        return null
    }

    private fun lineTimed(found: List<JSONObject>, seconds: Long): List<LyricLine>? {
        sameLength(found, seconds).forEach { o -> read(o, timed = true).let { if (it.any { l -> l.at != null }) return it } }
        return null
    }

    /**
     * Each word timed, from Lrcmux. It isn't documented, so anything unexpected, or it being down, just means
     * moving on to LRCLIB's line timings; the person looking at the lyrics never sees where they came from.
     */
    private suspend fun lrcmux(track: String, artist: String, seconds: Long): List<LyricLine>? = try {
        val url = "$LRCMUX?artist=${Web.encode(artist)}&title=${Web.encode(track)}&format=json&level=word"
        lrcmuxLines(JSONObject(Web.text(url)), seconds)
    } catch (e: IOException) {
        null
    } catch (e: JSONException) {
        null
    }

    /** Reads Lrcmux's answer: {"track": {"duration": seconds}, "meta": {"level": "word"}, "lines": [{"text", "start", "end", "words": [{"text", "start"}]}]}. */
    internal fun lrcmuxLines(o: JSONObject, seconds: Long): List<LyricLine>? {
        if (o.optJSONObject("meta")?.optString("level") != "word") return null
        // Timings for a different recording drift, as with LRCLIB.
        val length = o.optJSONObject("track")?.optDouble("duration", 0.0) ?: 0.0
        if (seconds <= 0 || abs(length - seconds) > SAME_LENGTH_SECONDS) return null
        val lines = o.optJSONArray("lines") ?: return null
        val read = (0 until lines.length()).mapNotNull { i ->
            val l = lines.optJSONObject(i) ?: return@mapNotNull null
            if (!l.has("start")) return@mapNotNull null
            val words = l.optJSONArray("words")?.let { w ->
                (0 until w.length()).mapNotNull { j -> w.optJSONObject(j)?.takeIf { it.has("start") }?.let { LyricWord(it.getLong("start"), it.optString("text")) } }
            }.orEmpty().filter { it.text.isNotEmpty() }.sortedBy { it.at }
            LyricLine(l.getLong("start"), l.optString("text").trim(), words, if (l.has("end")) l.getLong("end") else null)
        }.sortedBy { it.at }
        return read.takeIf { r -> r.any { it.words.isNotEmpty() } }
    }

    internal fun choose(found: JSONArray, seconds: Long): List<LyricLine> =
        (0 until found.length()).map(found::getJSONObject).let { all ->
            choose(all, seconds) ?: all.firstNotNullOfOrNull { o -> read(o, timed = false).ifEmpty { null } }.orEmpty()
        }

    /**
     * Reads the lines out of LRCLIB's "lyricsfile", a YAML document. It's always written by LRCLIB in the same plain
     * shape, so this reads just that rather than YAML in general:
     *
     *     lines:
     *     - text: It was just two lovers
     *       start_ms: 15250
     *       end_ms: 16217
     *       words:
     *       - text: 'It '
     *         start_ms: 15250
     */
    internal fun words(file: String): List<LyricLine> {
        class Line(var text: String = "", var at: Long? = null, var end: Long? = null, val words: MutableList<LyricWord> = mutableListOf())
        class Word(var text: String = "", var at: Long? = null)
        val lines = mutableListOf<Line>()
        var inLines = false
        var word: Word? = null
        var skipDeeperThan = -1
        fun keepWord() { val w = word ?: return; val at = w.at; if (at != null && w.text.isNotEmpty()) lines.lastOrNull()?.words?.add(LyricWord(at, w.text)); word = null }
        for (raw in file.lines()) {
            if (raw.isBlank()) continue
            val indent = raw.length - raw.trimStart().length
            // The rest of a block of text, such as the plain lyrics, which isn't needed.
            if (skipDeeperThan >= 0) { if (indent > skipDeeperThan) continue else skipDeeperThan = -1 }
            var body = raw.trimStart()
            val item = body.startsWith("- ")
            if (item) body = body.removePrefix("- ")
            val keyIndent = if (item) indent + 2 else indent
            val colon = body.indexOf(':')
            if (colon < 0) continue
            val key = body.substring(0, colon)
            val value = body.substring(colon + 1).trim()
            if (value.startsWith("|") || value.startsWith(">")) { skipDeeperThan = keyIndent; continue }
            if (keyIndent == 0) { inLines = key == "lines"; continue }
            if (!inLines) continue
            when {
                // A new line of lyrics.
                item && indent == 0 -> { keepWord(); lines += Line() }
                // A new word in the line's list.
                item -> { keepWord(); word = Word() }
            }
            val line = lines.lastOrNull() ?: continue
            val forWord = keyIndent >= 4 && word != null
            when (key) {
                "text" -> if (forWord) word!!.text = scalar(value) else line.text = scalar(value)
                "start_ms" -> value.toLongOrNull()?.let { if (forWord) word!!.at = it else line.at = it }
                "end_ms" -> if (!forWord) line.end = value.toLongOrNull()
            }
        }
        keepWord()
        return lines.filter { it.at != null }.sortedBy { it.at }.map { LyricLine(it.at, it.text.trim(), it.words.sortedBy { w -> w.at }, it.end) }
    }

    /** A YAML value as written: plain, 'single quoted' ('' is a quote) or "double quoted" with \ escapes. */
    internal fun scalar(value: String): String = when {
        value.length >= 2 && value.startsWith("'") && value.endsWith("'") -> value.substring(1, value.length - 1).replace("''", "'")
        value.length >= 2 && value.startsWith("\"") && value.endsWith("\"") -> buildString {
            val s = value.substring(1, value.length - 1)
            var i = 0
            while (i < s.length) {
                val c = s[i++]
                if (c != '\\' || i >= s.length) { append(c); continue }
                when (val e = s[i++]) {
                    'n' -> append('\n'); 't' -> append('\t'); 'r' -> Unit; '0' -> Unit
                    'x' -> { s.substring(i, minOf(i + 2, s.length)).toIntOrNull(16)?.let { append(it.toChar()) }; i += 2 }
                    'u' -> { s.substring(i, minOf(i + 4, s.length)).toIntOrNull(16)?.let { append(it.toChar()) }; i += 4 }
                    else -> append(e)
                }
            }
        }
        else -> value
    }

    private fun read(o: JSONObject, timed: Boolean): List<LyricLine> {
        val synced = if (timed && !o.isNull("syncedLyrics")) parse(o.optString("syncedLyrics")) else emptyList()
        if (synced.isNotEmpty() || o.isNull("plainLyrics")) return synced
        return o.optString("plainLyrics").lines().map { LyricLine(null, it.trim()) }.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
    }

    private val stamp = Regex("\\[(\\d+):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    /** The LRC format: "[01:02.50] words". A line sung twice can have two stamps. */
    internal fun parse(lrc: String): List<LyricLine> = lrc.lines().flatMap { line ->
        val text = line.replace(stamp, "").trim()
        stamp.findAll(line).map { m ->
            val (min, sec, part) = m.destructured
            LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + part.padEnd(3, '0').toLong(), text)
        }.toList()
    }.sortedBy { it.at }

    /** Index of the line being sung, or -1 before the first. */
    fun current(lines: List<LyricLine>, position: Long) = lines.indexOfLast { it.at != null && it.at <= position }

    // Video-style titles: "Song (Official Video)", "Song - Remastered 2011", "Song (feat. Someone)".
    internal fun cleanTitle(title: String) = title
        .replace(Regex("(?i)\\s*[(\\[][^)\\]]*\\b(?:official|video|audio|lyrics?|visuali[sz]er|remaster(?:ed)?|hd|4k|feat\\.?|ft\\.?|with)\\b[^)\\]]*[)\\]]"), "")
        .replace(Regex("(?i)\\s+-\\s+(?:\\d{4}\\s+)?remaster(?:ed)?.*$"), "")
        .replace(Regex("(?i)\\s+(?:feat\\.?|ft\\.?)\\s.*$"), "").trim()

    internal fun cleanArtist(artist: String) = artist.replace(Regex(" - Topic$|VEVO$"), "").split(Regex(", | • ")).first().trim()
}
