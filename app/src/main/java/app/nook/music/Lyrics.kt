package app.nook.music

import app.nook.data.Web
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

/** [at] is in milliseconds, or null when the words have no timings. */
data class LyricLine(val at: Long?, val text: String)

/** Words for the track that's playing, from LRCLIB's free database. */
object Lyrics {
    private const val HOST = "https://lrclib.net/api"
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
            if (seconds > 0) try {
                val exact = read(JSONObject(Web.text("$HOST/get?$query&duration=$seconds")), timed = true)
                if (exact.any { it.at != null }) return exact
            } catch (e: Web.HttpError) { if (e.code != 404) throw e }
            return choose(JSONArray(Web.text("$HOST/search?$query")), seconds)
        } catch (e: JSONException) { throw IOException(e) }
    }

    internal fun choose(found: JSONArray, seconds: Long): List<LyricLine> {
        val all = (0 until found.length()).map(found::getJSONObject)
        fun off(o: JSONObject) = abs(o.optDouble("duration", 0.0) - seconds)
        all.filter { seconds > 0 && off(it) <= SAME_LENGTH_SECONDS }.sortedBy(::off).forEach { o -> read(o, true).let { if (it.any { l -> l.at != null }) return it } }
        return all.firstNotNullOfOrNull { o -> read(o, timed = false).ifEmpty { null } }.orEmpty()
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
