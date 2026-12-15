package app.nook.data

import android.content.Context
import androidx.core.content.edit
import app.nook.home.NestAccount
import app.nook.music.Station
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime

enum class ThemeChoice(val label: String) { AUTO("Automatic"), LIGHT("Light"), DARK("Dark") }
enum class ClockSize(val label: String) { SMALL("Small"), MEDIUM("Medium"), LARGE("Large") }
enum class ClockPlace(val label: String) {
    BOTTOM_LEFT("Bottom left"), BOTTOM_CENTRE("Bottom centre"), CENTRE("Centre"), TOP_LEFT("Top left"),
}

/** How the clock looks. Size, place and the extra lines only apply to the photo face. */
data class ClockLook(
    val size: ClockSize = ClockSize.MEDIUM,
    val place: ClockPlace = ClockPlace.BOTTOM_LEFT,
    val twentyFourHour: Boolean = false,
    val showWeather: Boolean = true,
    val showDate: Boolean = true,
    /** Where the clock was dragged to, as fractions (0–1) of the room it has across and down. Null keeps it at [place]. */
    val x: Float? = null,
    val y: Float? = null,
)

/** What to do when somebody rings. */
enum class Doorbell(val label: String) { SHOW("Show who’s there"), SAY("Just tell me"), OFF("Nothing") }

data class Preferences(
    val geminiKey: String = "",
    val city: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val face: String = "photo",
    /** Content URIs we hold a lasting read grant for. */
    val photos: List<String> = emptyList(),
    val micMuted: Boolean = false,
    /** Empty for whichever is best. */
    val voice: String = "",
    /** How long to keep listening after a reply, so you can carry on talking. 0 turns it off. */
    val followUpSeconds: Int = 6,
    val showOverApps: Boolean = true,
    val doorbell: Doorbell = Doorbell.SHOW,
    val nest: NestAccount = NestAccount(),
    val theme: ThemeChoice = ThemeChoice.AUTO,
    val clock: ClockLook = ClockLook(),
    /** Packages the user has added to the launcher. Audio and video apps are there anyway. */
    val launcherApps: Set<String> = emptySet(),
    /** 0–1, used when Nook isn't allowed to change the brightness of the whole device. Null leaves it alone. */
    val brightness: Float? = null,
    /** Where to play songs asked for by name. Empty picks the best one installed. */
    val musicApp: String = "",
    /** Two letters, from the town. Empty until one is set. */
    val country: String = "",
    val lastStation: Station? = null,
    /** Which room of the home this Nook is in, so "the lights" means the ones nearby. */
    val room: String = "",
    val snoozeMinutes: Int = 9,
    /** How long before an alarm the screen starts to brighten. 0 turns it off. */
    val sunriseMinutes: Int = 20,
    val night: NightWhen = NightWhen.TIMES,
    val nightFrom: LocalTime = LocalTime.of(22, 0),
    val nightTo: LocalTime = LocalTime.of(7, 0),
    /** 0–1, on the same scale as the brightness slider. */
    val nightBrightness: Float = 0.15f,
    /** Keep Nook up to date on its own, downloading new versions over Wi-Fi. */
    val autoUpdate: Boolean = true,
    /** Where updates come from. Empty until Nook has a release to check, then the GitHub "latest" address. */
    val updateSource: String = Updater.DEFAULT_SOURCE,
    /** The size slider: multiplies the automatic fit-to-screen size. 1 leaves it as Nook picks. */
    val uiScale: Float = 1f,
)

/** Small settings, kept in app-private storage. Backups are off in the manifest, so the key stays on the device. */
class Settings(context: Context) {
    private val store = context.getSharedPreferences("nook", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val values = state.asStateFlow()

    fun change(block: (Preferences) -> Preferences) {
        state.update(block)
        val p = state.value
        store.edit {
            putString("geminiKey", p.geminiKey)
            putString("city", p.city)
            putString("latitude", p.latitude?.toString())
            putString("longitude", p.longitude?.toString())
            putString("face", p.face)
            putString("photos", p.photos.joinToString("\n"))
            putBoolean("micMuted", p.micMuted)
            putString("speaker", p.voice)
            putInt("followUpSeconds", p.followUpSeconds)
            putBoolean("showOverApps", p.showOverApps)
            putString("doorbell", p.doorbell.name)
            putString("nestProject", p.nest.project)
            putString("nestClient", p.nest.client)
            putString("nestSecret", p.nest.secret)
            putString("nestRefresh", p.nest.refresh)
            putString("nestFeed", p.nest.feed)
            putString("theme", p.theme.name)
            putString("clockSize", p.clock.size.name)
            putString("clockPlace", p.clock.place.name)
            putBoolean("clock24", p.clock.twentyFourHour)
            putBoolean("clockWeather", p.clock.showWeather)
            putBoolean("clockDate", p.clock.showDate)
            putFloat("clockX", p.clock.x ?: -1f)
            putFloat("clockY", p.clock.y ?: -1f)
            putStringSet("launcherApps", p.launcherApps)
            putString("brightness", p.brightness?.toString())
            putString("musicApp", p.musicApp)
            putString("country", p.country)
            putString("room", p.room)
            putInt("snoozeMinutes", p.snoozeMinutes)
            putInt("sunriseMinutes", p.sunriseMinutes)
            putString("night", p.night.name)
            putInt("nightFrom", p.nightFrom.toSecondOfDay())
            putInt("nightTo", p.nightTo.toSecondOfDay())
            putFloat("nightBrightness", p.nightBrightness)
            putBoolean("autoUpdate", p.autoUpdate)
            putString("updateSource", p.updateSource)
            putFloat("uiScale", p.uiScale)
            putString("lastStation", p.lastStation?.let { listOf(it.name, it.url, it.art.orEmpty(), it.about).joinToString("\n") })
        }
    }

    private fun read() = Preferences(
        geminiKey = store.getString("geminiKey", null).orEmpty(),
        city = store.getString("city", null).orEmpty(),
        latitude = store.getString("latitude", null)?.toDoubleOrNull(),
        longitude = store.getString("longitude", null)?.toDoubleOrNull(),
        face = store.getString("face", null) ?: "photo",
        photos = store.getString("photos", null)?.split("\n")?.filter { it.isNotEmpty() }.orEmpty(),
        micMuted = store.getBoolean("micMuted", false),
        voice = store.getString("speaker", null).orEmpty(),
        followUpSeconds = store.getInt("followUpSeconds", 6),
        showOverApps = store.getBoolean("showOverApps", true),
        doorbell = choice("doorbell", Doorbell.SHOW),
        nest = listOf("nestProject", "nestClient", "nestSecret", "nestRefresh", "nestFeed").map { store.getString(it, null).orEmpty() }
            .let { (project, client, secret, refresh, feed) -> NestAccount(project, client, secret, refresh, feed) },
        theme = choice("theme", ThemeChoice.AUTO),
        clock = ClockLook(
            choice("clockSize", ClockSize.MEDIUM), choice("clockPlace", ClockPlace.BOTTOM_LEFT), store.getBoolean("clock24", false),
            store.getBoolean("clockWeather", true), store.getBoolean("clockDate", true),
            x = store.getFloat("clockX", -1f).takeIf { it >= 0f }, y = store.getFloat("clockY", -1f).takeIf { it >= 0f },
        ),
        launcherApps = store.getStringSet("launcherApps", null)?.toSet().orEmpty(),
        brightness = store.getString("brightness", null)?.toFloatOrNull(),
        musicApp = store.getString("musicApp", null).orEmpty(),
        room = store.getString("room", null).orEmpty(),
        snoozeMinutes = store.getInt("snoozeMinutes", 9),
        sunriseMinutes = store.getInt("sunriseMinutes", 20),
        night = choice("night", NightWhen.TIMES),
        nightFrom = LocalTime.ofSecondOfDay(store.getInt("nightFrom", 22 * 3600).toLong()),
        nightTo = LocalTime.ofSecondOfDay(store.getInt("nightTo", 7 * 3600).toLong()),
        nightBrightness = store.getFloat("nightBrightness", 0.15f),
        autoUpdate = store.getBoolean("autoUpdate", true),
        updateSource = store.getString("updateSource", null) ?: Updater.DEFAULT_SOURCE,
        uiScale = store.getFloat("uiScale", 1f),
        country = store.getString("country", null).orEmpty(),
        lastStation = store.getString("lastStation", null)?.split("\n")?.takeIf { it.size == 4 }?.let { Station(it[0], it[1], it[2].ifEmpty { null }, it[3]) },
    )

    private inline fun <reified T : Enum<T>> choice(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == store.getString(key, null) } ?: default
}
