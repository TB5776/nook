package app.nook.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

enum class Sky(val words: String) {
    CLEAR("clear"), PARTLY("partly cloudy"), CLOUD("cloudy"), FOG("foggy"),
    RAIN("rainy"), SNOW("snowy"), STORM("stormy");

    /** For a screen, where "Sunny" reads better than "Clear" by day. */
    fun label(isDay: Boolean) = if (this == CLEAR && isDay) "Sunny" else words.replaceFirstChar(Char::uppercase)

    companion object {
        /** WMO weather codes, as used by Open-Meteo. */
        fun of(code: Int) = when (code) {
            0, 1 -> CLEAR
            2 -> PARTLY
            3 -> CLOUD
            45, 48 -> FOG
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            in 51..67, in 80..82 -> RAIN
            else -> CLOUD
        }
    }
}

data class Day(val sky: Sky, val high: Int, val low: Int, val rainChance: Int)
data class Weather(
    val temperature: Int, val sky: Sky, val isDay: Boolean, val today: Day, val tomorrow: Day, val sunrise: LocalTime? = null, val sunset: LocalTime? = null,
    /** US air quality index, 0 and up. Null when it couldn't be fetched. */
    val aqi: Int? = null,
)

/** Current conditions from Open-Meteo, which is free for non-commercial use and needs no key. */
class WeatherSource(private val settings: Settings) {
    private val state = MutableStateFlow<Weather?>(null)
    val weather = state.asStateFlow()

    /** Runs for as long as the app does, refreshing on a schedule and whenever the location changes. */
    suspend fun keepFresh() {
        settings.values.map { it.latitude to it.longitude }.distinctUntilChanged().collectLatest { (lat, lon) ->
            state.value = null
            if (lat == null || lon == null) return@collectLatest
            if (settings.values.value.country.isEmpty()) addCountry(lat)
            var failures = 0
            while (true) {
                try {
                    state.value = parse(Web.text(url(lat, lon))).copy(aqi = airQuality(lat, lon))
                    failures = 0
                } catch (e: IOException) {
                    failures++
                } catch (e: JSONException) {
                    failures++
                }
                // Old weather is worse than none once it's a few hours stale.
                if (failures > 12) state.value = null
                delay(if (failures in 1..3) 60_000L else 30 * 60_000L)
            }
        }
    }

    /** For towns saved before Nook kept the country, which the radio uses. */
    private suspend fun addCountry(latitude: Double) = try {
        val found = JSONObject(Web.text("https://geocoding-api.open-meteo.com/v1/search?count=10&language=en&name=${Web.encode(settings.values.value.city)}")).optJSONArray("results")
        val same = found?.let { all -> (0 until all.length()).map(all::getJSONObject) }?.firstOrNull { abs(it.optDouble("latitude") - latitude) < 0.01 }
        if (same != null) settings.change { it.copy(country = same.optString("country_code")) }
        Unit
    } catch (_: IOException) { } catch (_: JSONException) { }

    /** Looks a place up by name and saves it. Returns the full name found, or null if there's no such place. */
    @Throws(IOException::class)
    suspend fun setCity(name: String): String? {
        val query = Web.encode(name.trim())
        val found = JSONObject(Web.text("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&name=$query"))
            .optJSONArray("results")?.optJSONObject(0) ?: return null
        settings.change {
            it.copy(city = found.getString("name"), latitude = found.getDouble("latitude"), longitude = found.getDouble("longitude"), country = found.optString("country_code"))
        }
        return listOf("name", "admin1", "country").map { found.optString(it) }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
    }

    /** From the same free service. Optional: the weather still shows without it. */
    private suspend fun airQuality(lat: Double, lon: Double): Int? = try {
        parseAqi(Web.text("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"))
    } catch (_: IOException) { null } catch (_: JSONException) { null }

    private fun url(lat: Double, lon: Double) =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto&forecast_days=2" +
            "&current=temperature_2m,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset"

    companion object {
        internal fun parseAqi(text: String): Int? =
            JSONObject(text).optJSONObject("current")?.optDouble("us_aqi")?.takeUnless { it.isNaN() }?.roundToInt()

        internal fun parse(text: String): Weather {
            val json = JSONObject(text)
            val now = json.getJSONObject("current")
            val daily = json.getJSONObject("daily")
            fun day(i: Int) = Day(
                Sky.of(daily.getJSONArray("weather_code").getInt(i)),
                daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                daily.getJSONArray("precipitation_probability_max").optInt(i, 0),
            )
            /** Missing where the sun doesn't rise or set that day. */
            fun sun(name: String): LocalTime? = try { daily.optJSONArray(name)?.optString(0)?.let(LocalDateTime::parse)?.toLocalTime() } catch (_: DateTimeException) { null }
            return Weather(
                now.getDouble("temperature_2m").roundToInt(), Sky.of(now.getInt("weather_code")),
                now.getInt("is_day") == 1, day(0), day(1), sun("sunrise"), sun("sunset"),
            )
        }
    }
}
