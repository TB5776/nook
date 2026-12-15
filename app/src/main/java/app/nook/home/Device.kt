package app.nook.home

/** The sorts of thing Nook controls. Locks, garage doors and alarms are left out on purpose: voices are easy to copy. */
enum class Kind(val title: String, words: String) {
    LIGHT("Lights", "light lights lamp lamps bulb bulbs"),
    THERMOSTAT("Heating", "heating thermostat thermostats radiator radiators heater"),
    FAN("Fans", "fan fans"),
    TV("TVs", "tv tvs telly television"),
    SPEAKER("Speakers", "speaker speakers soundbar"),
    PLUG("Plugs", "plug plugs socket sockets switch"),
    CAMERA("Cameras", "camera cameras cam cams"),
    DOORBELL("Doorbells", "doorbell doorbells"),
    ;

    val words = words.split(' ').toSet()

    companion object {
        fun called(word: String) = entries.firstOrNull { word in it.words }
        val allWords = entries.flatMap { it.words }
    }
}

/** A colour or a kind of white a light can be. [hue] is null for whites, which have a [kelvin] instead. */
enum class Shade(val title: String, val hue: Int? = null, val saturation: Int = 100, val kelvin: Int? = null, vararg names: String) {
    WARM("Warm white", kelvin = 2700, names = arrayOf("warm white", "warm", "soft white", "yellowish")),
    COOL("Cool white", kelvin = 4500, names = arrayOf("cool white", "cool", "white", "neutral")),
    DAYLIGHT("Daylight", kelvin = 6500, names = arrayOf("daylight", "bright white", "cold white")),
    RED("Red", 0), ORANGE("Orange", 28), YELLOW("Yellow", 52), GREEN("Green", 120), TEAL("Teal", 175, names = arrayOf("turquoise", "cyan")),
    BLUE("Blue", 225), PURPLE("Purple", 272, names = arrayOf("violet", "lilac")), PINK("Pink", 322, 75, names = arrayOf("magenta")),
    ;

    val names = names.toSet() + title.lowercase()

    companion object { fun called(words: String) = entries.firstOrNull { words.trim().removeSuffix(" light") in it.names } }
}

/** Anything null is something the device can't do, or won't say. */
data class Device(
    val id: String,
    val name: String,
    val room: String,
    val kind: Kind,
    val online: Boolean = true,
    val on: Boolean? = null,
    /** 0–100: how bright, how fast or how loud. */
    val level: Int? = null,
    val whites: Boolean = false,
    val colours: Boolean = false,
    val shade: Shade? = null,
    /** In Celsius. */
    val target: Double? = null,
    val current: Double? = null,
) {
    val watchable get() = kind == Kind.CAMERA || kind == Kind.DOORBELL
    /** More to it than on and off. */
    val hasMore get() = level != null || whites || colours || target != null
}

sealed interface Change {
    data class Power(val on: Boolean) : Change
    data class Step(val up: Boolean) : Change
    data class Level(val percent: Int) : Change
    data class Target(val celsius: Double) : Change
    /** A number on its own, until it's known whether it's for a light or the heating. */
    data class Number(val value: Double) : Change
    data class Paint(val shade: Shade) : Change
}

val TARGETS = 5.0..30.0

/** What [change] means for this device, or null if it can't do that. */
fun Device.settle(change: Change): Change? = when (change) {
    is Change.Power -> change.takeIf { on != null }
    is Change.Level -> change.takeIf { level != null }
    is Change.Target -> change.takeIf { target != null }
    is Change.Number -> if (target != null) Change.Target(change.value) else settle(Change.Level(change.value.toInt().coerceIn(0, 100)))
    is Change.Step -> when {
        target != null -> Change.Target((target + if (change.up) 1 else -1).coerceIn(TARGETS.start, TARGETS.endInclusive))
        // Volume. Louder doesn't mean "on", and a fifth at a time is a lot.
        level != null && (kind == Kind.TV || kind == Kind.SPEAKER) -> if (on == false) null else Change.Level((level + if (change.up) 10 else -10).coerceIn(0, 100))
        level != null -> Change.Level(((if (on == false) 0 else level) + if (change.up) 20 else -20).coerceIn(if (change.up) 1 else 5, 100))
        else -> null
    }
    is Change.Paint -> change.takeIf { if (change.shade.hue == null) whites || colours else colours }
}

/** How the device will be once a settled [change] has gone through. */
fun Device.with(change: Change): Device = when (change) {
    is Change.Power -> copy(on = change.on)
    is Change.Level -> copy(level = change.percent, on = if (on == null || kind == Kind.TV || kind == Kind.SPEAKER) on else change.percent > 0)
    is Change.Target -> copy(target = change.celsius)
    is Change.Paint -> copy(shade = change.shade, on = if (on == null) null else true)
    is Change.Step, is Change.Number -> this
}
