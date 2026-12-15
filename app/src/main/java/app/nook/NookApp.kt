package app.nook

import android.app.Application
import app.nook.data.Alarms
import app.nook.data.Night
import app.nook.data.Schedule
import app.nook.data.Settings
import app.nook.data.Cloud
import app.nook.data.Updater
import app.nook.data.WeatherSource
import android.util.Log
import kotlinx.coroutines.flow.map
import app.nook.home.Cameras
import app.nook.home.Nest
import app.nook.home.SmartHome
import app.nook.home.WithNest
import app.nook.home.homeLink
import app.nook.music.Player
import app.nook.music.Station
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class Phase { IDLE, LISTENING, THINKING, REPLYING }

/**
 * What the assistant is doing, for the screen to draw. While listening for a follow-up, [reply] is still the
 * previous answer.
 */
data class Conversation(val phase: Phase = Phase.IDLE, val heard: String = "", val reply: String = "")

sealed interface MicState {
    data object Starting : MicState
    data object Listening : MicState
    data object Muted : MicState
    data object NeedsPermission : MicState
    data class Failed(val why: String) : MicState
}

enum class Show { PLAYER, STATIONS, TIMER, ALARMS, MORNING }

/** Shared state between the voice service and the screen. */
class NookApp : Application() {
    val scope = MainScope()
    lateinit var settings: Settings
    lateinit var schedule: Schedule
    lateinit var alarms: Alarms
    lateinit var night: Night
    lateinit var weather: WeatherSource
    lateinit var player: Player
    lateinit var home: SmartHome
    lateinit var cameras: Cameras
    lateinit var cloud: Cloud
    lateinit var nest: Nest
    lateinit var updater: Updater

    val conversation = MutableStateFlow(Conversation())
    val mic = MutableStateFlow<MicState>(MicState.Starting)
    /** Whether the home screen is in front. */
    val homeVisible = MutableStateFlow(false)
    /** The last list of radio stations, so "play the first one" knows which is meant. */
    val stations = MutableStateFlow<List<Station>>(emptyList())
    /** The app Nook last opened, until the home screen is back. The island doesn't repeat what that app already shows. */
    var opened: String? = null
    /** Something of Nook's is covering the whole screen while a music app gets going. */
    val covered = MutableStateFlow(false)
    /** Things for the home screen to bring up. */
    val show = MutableSharedFlow<Show>(extraBufferCapacity = 2)

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        schedule = Schedule(this)
        alarms = Alarms(this)
        alarms.arm()
        weather = WeatherSource(settings)
        night = Night(this, settings, weather)
        night.run(scope)
        player = Player(this)
        player.watch()
        nest = Nest(scope, { settings.values.value.nest }, settings.values.map { it.nest }, { change -> settings.change { it.copy(nest = change(it.nest)) } },
            { what, e -> if (e == null) Log.i("Nook", what) else Log.w("Nook", "$what: ${e.message}") })
        home = SmartHome(scope, settings, WithNest(homeLink(this), nest, scope))
        cameras = Cameras(this, scope)
        updater = Updater(this) { settings.values.value.updateSource }
        cloud = Cloud(this, scope)
        cloud.start()
        scope.launch { weather.keepFresh() }
    }
}
