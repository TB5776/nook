package app.nook.home

import androidx.activity.ComponentActivity
import app.nook.data.Settings
import app.nook.home.Finder.Found
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Whatever Nook reaches the devices through. */
interface HomeLink {
    sealed interface State {
        data object Starting : State
        /** Can't work here at all. [why] is shown as it is. */
        data class Unavailable(val why: String) : State
        data object SignedOut : State
        data class Ready(val devices: List<Device>) : State
    }

    val state: StateFlow<State>
    /** Must be called as each screen is created, before it's shown, so it can ask for things later. */
    fun attach(activity: ComponentActivity) = Unit
    /** Brings up the sign-in, or lets them change which home it is. Returns what went wrong, if anything did. */
    suspend fun connect(): String?
    /** Returns false if the device didn't take it. */
    suspend fun change(id: String, change: Change): Boolean

    /** The answer to a request for live video. It stops after [seconds] unless it's asked for again. */
    class Live(val answer: String, val session: String, val seconds: Int)
    /** [offer] and the answer are in WebRTC's own format. Null if the camera or Google won't. */
    suspend fun watch(id: String, offer: String): Live? = null
    /** Returns how much longer there is, or null if it can't go on. */
    suspend fun watchLonger(id: String, session: String): Int? = null
    suspend fun stopWatching(id: String, session: String) = Unit
    /** Whether the camera can play our voice at all. */
    fun talks(id: String) = false
    /** Whether whoever is at the camera should hear us. Returns false if it can't do that. */
    suspend fun talk(id: String, session: String, on: Boolean): Boolean = false
    /** The ids of doorbells, as they're pressed. */
    val rings: Flow<String> get() = emptyFlow()
}

/** Everything Nook knows about the home, and what it says when asked to change it. */
@OptIn(ExperimentalCoroutinesApi::class)
class SmartHome(private val scope: CoroutineScope, private val settings: Settings, link: HomeLink) {
    private val link = MutableStateFlow(link)
    /** Changes that are on their way, shown as if they'd already happened. */
    private val sent = MutableStateFlow<Map<String, List<Change>>>(emptyMap())

    val state: StateFlow<HomeLink.State> = combine(this.link.flatMapLatest { it.state }, sent) { state, sent ->
        if (state !is HomeLink.State.Ready) state
        else state.copy(devices = state.devices.map { d -> sent[d.id].orEmpty().fold(d) { device, change -> device.with(change) } })
    }.stateIn(scope, SharingStarted.Eagerly, HomeLink.State.Starting)

    val devices get() = (state.value as? HomeLink.State.Ready)?.devices.orEmpty()

    /** For live video, which needs more than one quick answer. */
    val source get() = link.value
    val rings: Flow<String> = this.link.flatMapLatest { it.rings }

    fun use(other: HomeLink) { link.value = other }
    fun attach(activity: ComponentActivity) = link.value.attach(activity)
    suspend fun connect() = link.value.connect()

    /** From the screen, where the control itself shows what happened. */
    fun change(device: Device, change: Change) { scope.launch { send(device, change) } }

    private suspend fun send(device: Device, change: Change): Boolean {
        val settled = device.settle(change) ?: return false
        if (!device.online) return false
        sent.update { it + (device.id to it[device.id].orEmpty() + settled) }
        val worked = withTimeoutOrNull(TIMEOUT_MS) { link.value.change(device.id, settled) } ?: false
        // The device's own report follows shortly. Without a wait, its control would flick back and forth.
        scope.launch {
            if (worked) delay(SETTLE_MS)
            sent.update { all ->
                val left = all[device.id].orEmpty().toMutableList().apply { remove(settled) }
                if (left.isEmpty()) all - device.id else all + (device.id to left)
            }
        }
        return worked
    }

    private fun here() = settings.values.value.room
    /** Finds the camera [target] means, or says why not. Without one, it's whichever sees the front door. */
    fun camera(target: String?): Pair<Device?, String> {
        notReady()?.let { return null to it }
        val cameras = devices.filter { it.watchable }
        if (cameras.isEmpty()) return null to "You haven't connected any cameras yet. You can connect Nest cameras in settings, under Assistant."
        if (target == null) (cameras.firstOrNull { it.kind == Kind.DOORBELL } ?: cameras.firstOrNull { "door" in it.name.lowercase() } ?: cameras.singleOrNull())?.let { return it to "" }
        // A doorbell is a camera too, however it's asked for.
        val found = target?.let { t -> listOf(t, t.replace("camera", "doorbell"), t.replace(Regex(" ?\\b(?:camera|doorbell)\\b"), "")).distinct().filter { it.isNotEmpty() }
            .map { Finder.find(it, cameras, here()) } }.orEmpty()
        (found.firstOrNull { it is Found.These && it.devices.size == 1 } as? Found.These)?.let { return it.devices[0] to "" }
        if (found.isNotEmpty() && found.all { it == Found.Nothing }) return null to "I can't find ${target!!.withThe()}."
        return if (cameras.size == 1) cameras[0] to "" else null to which(cameras)
    }

    /** Whether [target] is one of theirs. Tells "turn on the tree" from "turn on the charm". */
    fun knows(target: String) = Finder.find(target, devices, here()) != Found.Nothing

    fun hasRoom(name: String) = devices.any { it.room.equals(name, ignoreCase = true) }

    private fun notReady() = when (val s = state.value) {
        is HomeLink.State.Ready -> if (s.devices.isEmpty()) "There's nothing in your Google Home that I can control." else null
        HomeLink.State.Starting -> "I'm still connecting to your home. Try again in a moment."
        HomeLink.State.SignedOut -> "I'm not connected to your home yet. Swipe in from the right to connect."
        is HomeLink.State.Unavailable -> "I'm not connected to your smart home yet."
    }

    /** Returns what to say. */
    suspend fun handle(target: String, change: Change): String {
        notReady()?.let { return it }
        val found = when (val f = Finder.find(target, devices, here())) {
            is Found.These -> f.devices
            is Found.Which -> return which(f.devices)
            Found.Nothing -> return "I can't find ${target.withThe()}."
        }
        val able = found.filter { it.settle(change) != null }
            // Anything could be plugged in, such as a kettle or a heater. Turning on "everything" isn't asking for those.
            .filter { found.size == 1 || change != Change.Power(true) || it.kind != Kind.PLUG || "everything" !in target }
        if (able.isEmpty()) return "${name(target, found).withThe().capital()} can't do that."
        val degrees = able.firstNotNullOfOrNull { (it.settle(change) as? Change.Target)?.celsius }
        if (degrees != null && degrees !in TARGETS) return "I can set the heating between ${TARGETS.start.toInt()} and ${TARGETS.endInclusive.toInt()} degrees."

        val results = coroutineScope { able.map { async { it to send(it, change) } }.awaitAll() }
        val worked = results.filter { it.second }.map { it.first }
        val failed = results.filter { !it.second }.map { it.first }
        if (worked.isEmpty()) return if (failed.size == 1) "${failed[0].name.withThe().capital()} isn't responding." else "They aren't responding."
        val done = "Okay, ${name(target, able)} ${outcome(worked[0], worked[0].settle(change)!!)}."
        return if (failed.isEmpty()) done else "$done ${failed.joinToString(" and ") { it.name.withThe() }.capital()} ${if (failed.size == 1) "isn't" else "aren't"} responding."
    }

    private fun outcome(device: Device, change: Change) = when (change) {
        is Change.Power -> if (change.on) "on" else "off"
        is Change.Level -> "at ${change.percent} percent"
        is Change.Target -> "set to ${degrees(change.celsius)}"
        is Change.Paint -> "set to ${change.shade.title.lowercase()}"
        is Change.Step, is Change.Number -> if (device.on == false) "off" else "on"
    }

    /** "Is the bedroom light on?" */
    fun describe(target: String): String {
        notReady()?.let { return it }
        return when (val f = Finder.find(target, devices, here())) {
            is Found.Which -> which(f.devices)
            Found.Nothing -> "I can't find ${target.withThe()}."
            is Found.These -> if (f.devices.size == 1) "${f.devices[0].name.withThe().capital()} ${status(f.devices[0])}." else {
                val on = f.devices.filter { it.on == true }
                val words = name(target, f.devices).withThe()
                when (on.size) {
                    0 -> "${words.capital()} are off."
                    f.devices.size -> "${words.capital()} are all on."
                    else -> "${on.joinToString(" and ") { it.name.withThe() }.capital()} ${if (on.size == 1) "is" else "are"} on. The rest are off."
                }
            }
        }
    }

    /** "What's the temperature in here?" [room] is empty for wherever. */
    fun temperature(room: String): String {
        notReady()?.let { return it }
        val sensing = devices.filter { it.online && it.current != null }
        if (sensing.isEmpty()) return "Nothing in your home tells me the temperature."
        val wanted = room.ifEmpty { here() }
        val one = sensing.firstOrNull { it.room.equals(wanted, ignoreCase = true) }
            ?: if (room.isEmpty()) sensing[0] else return "Nothing tells me the temperature in the $room."
        val target = one.target?.takeIf { one.on != false }?.let { ", and the heating is set to ${degrees(it)}" }.orEmpty()
        return "It's ${degrees(one.current!!)} in the ${one.room.lowercase().ifEmpty { "house" }}$target."
    }

    private fun status(d: Device) = when {
        !d.online -> "isn't responding"
        d.watchable -> "is connected"
        d.on == false -> "is off"
        d.target != null -> "is set to ${degrees(d.target)}" + d.current?.let { ", and it's ${degrees(it)} now" }.orEmpty()
        d.on == null -> "is connected"
        d.level != null && d.kind != Kind.TV -> "is on, at ${d.level} percent"
        else -> "is on"
    }

    /** For Gemini, so it can tell which device is meant. */
    fun forGemini() = devices.map { "${it.name}, ${it.kind.name.lowercase()}${if (it.room.isEmpty()) "" else " in the ${it.room}"}, ${status(it).removePrefix("is ")}" }

    private fun which(devices: List<Device>) = "Which one? There's " + devices.take(5).map { it.name.withThe() }
        .let { if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last() } + "."

    private fun name(target: String, found: List<Device>) = if (found.size == 1) found[0].name.lowerFirst() else target.replace(Regex("^(?:the|my|our) "), "")

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 2_500L
        fun String.capital() = replaceFirstChar(Char::uppercase)
        /** Leaves names like "TV" and "LED strip" alone. */
        fun String.lowerFirst() = split(' ').joinToString(" ") { w -> if (w.length > 1 && w[1].isUpperCase()) w else w.replaceFirstChar(Char::lowercase) }
        fun String.withThe() = lowerFirst().let { if (Regex("^(?:the|my|our|all|everything|every|both)\\b.*").matches(it) || "'s " in it) it else "the $it" }
    }
}

/** 21.0 is "21 degrees", 20.5 "20.5 degrees". */
internal fun degrees(celsius: Double) = number(celsius) + " degrees"
internal fun number(celsius: Double) = ((celsius * 2).roundToInt() / 2.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
