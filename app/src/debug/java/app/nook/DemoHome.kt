package app.nook

import app.nook.home.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A made-up home, for trying things out without one. Slow to answer, like the real thing. */
class DemoHome(app: NookApp) : HomeLink {
    private val camera by lazy { DemoCamera(app) }
    override val state = MutableStateFlow<HomeLink.State>(HomeLink.State.Ready(listOf(
        Device("1", "Ceiling light", "Bedroom", Kind.LIGHT, on = true, level = 80, whites = true, colours = true),
        Device("2", "Desk lamp", "Bedroom", Kind.LIGHT, on = false, level = 40, whites = true),
        Device("3", "Fan", "Bedroom", Kind.FAN, on = true, level = 60),
        Device("4", "Kitchen light", "Kitchen", Kind.LIGHT, on = true, level = 100),
        Device("5", "Worktop strip", "Kitchen", Kind.LIGHT, on = false, level = 50, colours = true, whites = true),
        Device("6", "Kettle", "Kitchen", Kind.PLUG, on = false),
        Device("7", "Thermostat", "Hallway", Kind.THERMOSTAT, on = true, target = 20.0, current = 18.5),
        Device("8", "TV", "Living room", Kind.TV, on = false, level = 25),
        Device("9", "Christmas tree", "Living room", Kind.PLUG, on = false),
        Device("10", "Floor lamp", "Living room", Kind.LIGHT, online = false, on = false, level = 50),
        Device("11", "Front door", "Hallway", Kind.DOORBELL),
        Device("12", "Garden", "Outside", Kind.CAMERA),
    )))

    override val rings = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override suspend fun watch(id: String, offer: String): HomeLink.Live? {
        delay(800)
        // The garden camera is out of order.
        if (id != "11") return null
        return camera.answer(offer)?.let { HomeLink.Live(it, "demo", 30) }
    }
    override suspend fun watchLonger(id: String, session: String) = 30
    override suspend fun stopWatching(id: String, session: String) = camera.stop()
    override fun talks(id: String) = true
    override suspend fun talk(id: String, session: String, on: Boolean) = true

    override suspend fun connect() = null
    override suspend fun change(id: String, change: Change): Boolean {
        delay(600)
        state.update { s -> (s as HomeLink.State.Ready).copy(devices = s.devices.map { if (it.id == id) it.with(change) else it }) }
        return true
    }
}
