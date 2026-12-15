package app.nook.music

import app.nook.data.Web
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.Locale

data class Station(val name: String, val url: String, val art: String? = null, val about: String = "")

/** Finds stations in radio-browser.info, a free directory kept up by volunteers. */
object Stations {
    private const val HOST = "https://all.api.radio-browser.info/json/stations/search?hidebroken=true&order=clickcount&reverse=true"
    private const val NEAR_METRES = 60_000

    /** Best match first. [country] is two letters, or empty to look everywhere. */
    @Throws(IOException::class)
    suspend fun search(name: String, country: String, town: String): List<Station> {
        for (wanted in spellings(name)) {
            val places = if (country.isEmpty()) listOf("") else listOf("&countrycode=$country", "")
            for (place in places) {
                val found = parse(Web.text("$HOST&limit=30&name=${Web.encode(wanted)}$place"))
                if (found.isNotEmpty()) return rank(found, wanted, town)
            }
        }
        return emptyList()
    }

    @Throws(IOException::class)
    suspend fun near(latitude: Double?, longitude: Double?, country: String): List<Station> {
        val local = if (latitude == null || longitude == null) emptyList()
            else parse(Web.text("$HOST&limit=40&geo_lat=$latitude&geo_long=$longitude&geo_distance=$NEAR_METRES"))
        // Few stations give their position, so top the list up with the country's favourites.
        val national = if (country.isEmpty() || local.size >= SHOWN) emptyList() else parse(Web.text("$HOST&limit=40&countrycode=$country"))
        return (local + national).distinctBy { key(it.name) }.take(SHOWN)
    }

    /** Speech writes "radio two" where the directory has "Radio 2", and people say "Heart radio" for "Heart". */
    internal fun spellings(name: String): List<String> {
        val digits = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        val numbered = name.split(' ').joinToString(" ") { w -> digits.indexOf(w.lowercase()).let { if (it >= 0) "${it + 1}" else w } }
        return listOf(numbered, name, numbered.replace(Regex("(?i) (?:radio|fm|station)$"), "")).filter { it.isNotBlank() }.distinct()
    }

    internal fun rank(found: List<Station>, wanted: String, town: String = ""): List<Station> {
        val want = key(wanted)
        // Sorting keeps the directory's order, most listened to first, within each group.
        val pictures = found.filter { it.art != null }.associate { key(it.name) to it.art }
        return found.map { if (it.art == null) it.copy(art = pictures[key(it.name)]) else it }.sortedBy { val k = key(it.name); when {
            k == want || k == "bbc$want" -> 0
            // "Capital FM (Birmingham)", for someone there.
            k.startsWith(want) && town.isNotEmpty() && key(town) in k -> 1
            k.startsWith(want) -> 2
            else -> 3
        } }
    }

    private fun key(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    @Throws(IOException::class)
    internal fun parse(text: String): List<Station> = try {
        val all = JSONArray(text)
        (0 until all.length()).map(all::getJSONObject).mapNotNull {
            val url = it.optString("url_resolved").ifEmpty { it.optString("url") }
            // Entries often carry slogans: " CAPITAL - The UK's No.1 Hit Music Station".
            val name = it.optString("name").trim().split(Regex(" - |: | \\| ")).first()
                .replace(Regex("(?i)\\s*[(\\[]?\\b\\d+ ?k(?:bps|bit/s|b)?\\b[)\\]]?"), "").trim()
            // A few are television channels.
            val video = Regex("(?i)\\b\\d{3,4}p\\b").containsMatchIn(it.optString("name"))
            if (!url.startsWith("http") || name.isEmpty() || video) return@mapNotNull null
            val place = listOf(it.optString("state"), it.optString("countrycode").let { c -> if (c.length == 2) Locale.Builder().setRegion(c).build().displayCountry else "" })
                .filter { p -> p.isNotEmpty() && p != "null" }.distinct().joinToString(", ")
            Station(name, url, it.optString("favicon").takeIf { f -> f.startsWith("http") }, place)
        }
    } catch (e: JSONException) { throw IOException(e) }

    private const val SHOWN = 18
}
