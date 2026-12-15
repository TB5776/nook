package app.nook.home

import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import app.nook.NookApp
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.home.*
import com.google.home.annotation.HomeExperimentalApi
import com.google.home.google.*
import com.google.home.matter.standard.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** Google Home, if this device has what it needs. */
internal fun homeLink(app: NookApp): HomeLink {
    val google = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app)
    val why = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "Google Home needs Android 10 or newer."
        google == ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "Update Google Play services to connect to Google Home."
        google != ConnectionResult.SUCCESS -> "Google Home needs Google Play services, which this device doesn’t have."
        else -> return GoogleHome(app)
    }
    return object : HomeLink {
        override val state = MutableStateFlow(HomeLink.State.Unavailable(why))
        override suspend fun connect() = why
        override suspend fun change(id: String, change: Change) = false
    }
}

/** What each of Google's types is to Nook. Anything missing, such as a lock, is left alone. */
private val KINDS: Map<DeviceTypeFactory<out DeviceType>, Kind> = mapOf(
    OnOffLightDevice to Kind.LIGHT, DimmableLightDevice to Kind.LIGHT, ColorTemperatureLightDevice to Kind.LIGHT, ExtendedColorLightDevice to Kind.LIGHT,
    OnOffLightSwitchDevice to Kind.LIGHT, DimmerSwitchDevice to Kind.LIGHT, ColorDimmerSwitchDevice to Kind.LIGHT,
    ThermostatDevice to Kind.THERMOSTAT, GoogleRadiatorDevice to Kind.THERMOSTAT,
    FanDevice to Kind.FAN,
    GoogleTVDevice to Kind.TV, BasicVideoPlayerDevice to Kind.TV, CastingVideoPlayerDevice to Kind.TV, GoogleStreamingStickDevice to Kind.TV,
    GoogleStreamingBoxDevice to Kind.TV, GoogleSetTopBoxDevice to Kind.TV,
    SpeakerDevice to Kind.SPEAKER, GoogleSoundbarDevice to Kind.SPEAKER, GoogleStreamingSoundbarDevice to Kind.SPEAKER,
    GoogleAudioVideoReceiverDevice to Kind.SPEAKER, GoogleDisplayDevice to Kind.SPEAKER, GoogleSpeakerPairDevice to Kind.SPEAKER,
    OnOffPluginUnitDevice to Kind.PLUG, DimmablePlugInUnitDevice to Kind.PLUG,
    GoogleDoorbellDevice to Kind.DOORBELL, GoogleCameraDevice to Kind.CAMERA,
)

private val TRAITS: List<TraitFactory<out Trait>> = listOf(OnOff, LevelControl, ColorControl, ExtendedColorControl, FanControl, Thermostat, TemperatureMeasurement, Volume,
    WebRtcLiveView, DoorbellPress, CameraEventStream)

@OptIn(ExperimentalCoroutinesApi::class, HomeExperimentalApi::class)
private class GoogleHome(app: NookApp) : HomeLink {
    private val client: HomeClient = Home.getClient(app, HomeConfig(coroutineContext = Dispatchers.IO, factoryRegistry = FactoryRegistry(TRAITS, KINDS.keys.toList())))
    /** The latest of each, to send changes to. */
    @Volatile private var types = emptyMap<String, DeviceType>()
    @Volatile private var views = emptyMap<String, WebRtcLiveView>()
    private val bells = MutableStateFlow(emptyMap<String, DeviceType>())

    override val state: StateFlow<HomeLink.State> = client.hasPermissions().flatMapLatest { allowed ->
        when (allowed) {
            PermissionsState.GRANTED -> home()
            PermissionsState.NOT_GRANTED -> flowOf(HomeLink.State.SignedOut)
            PermissionsState.PERMISSIONS_STATE_UNAVAILABLE -> flowOf(HomeLink.State.Unavailable("Google Home isn’t answering. Check that Google Play services is up to date."))
            PermissionsState.PERMISSIONS_STATE_UNINITIALIZED -> flowOf(HomeLink.State.Starting)
        }
    }.retryWhen { e, tries ->
        if (e !is HomeException) throw e
        Log.w(TAG, "Lost the home, trying again", e)
        delay((5_000L shl tries.coerceAtMost(5).toInt()))
        true
    }.stateIn(app.scope, SharingStarted.Eagerly, HomeLink.State.Starting)

    init {
        // Cameras and doorbells are each allowed separately, so this is the first place to look if one is missing.
        app.scope.launch {
            state.first { it is HomeLink.State.Ready }
            try { client.structures().first().forEach { s -> Log.i(TAG, "Allowed: " + s.consentedDeviceTypes().first().mapNotNull(KINDS::get).distinct()) } }
            catch (e: HomeException) { Log.w(TAG, "Can't tell what's allowed", e) }
        }
    }

    private fun home(): Flow<HomeLink.State> = combine(client.devices(), client.rooms()) { devices, rooms -> devices to rooms.associate { it.id.id to it.name } }
        .flatMapLatest { (devices, rooms) ->
            if (devices.isEmpty()) flowOf(emptyList())
            else combine(devices.map { d -> d.types().map { types -> d to types } }) { it.toList() }
                .onEach { all -> views = all.mapNotNull { (d, types) -> types.firstNotNullOfOrNull { it.trait(WebRtcLiveView) }?.let { d.id.id to it } }.toMap() }
                .onEach(::note)
                .map { all -> all.mapNotNull { (d, types) -> pick(types)?.let { (type, kind) -> Triple(d, type, kind) } } }
                .onEach { known ->
                    types = known.associate { (d, type, _) -> d.id.id to type }
                    bells.value = known.filter { (_, _, kind) -> kind == Kind.DOORBELL }.associate { (d, type, _) -> d.id.id to type }
                }
                .map { known -> known.map { (d, type, kind) -> describe(d, type, kind, d.roomId?.id?.let(rooms::get).orEmpty()) } }
        }.map { HomeLink.State.Ready(it) }

    private var noted = ""
    /** Says what Google has that Nook leaves alone, for working out why something's missing. */
    private fun note(all: List<Pair<HomeDevice, Set<DeviceType>>>) {
        val skipped = all.filter { (_, types) -> pick(types) == null }.map { (_, types) -> types.map { it.javaClass.simpleName }.ifEmpty { listOf("nothing known") }.joinToString("+") }
        val line = "${all.size} devices, ${views.size} with live view, left alone: $skipped"
        if (line != noted) Log.i(TAG, line)
        noted = line
    }

    /** A device can be several things at once. Go by what it mainly is, so a TV with a speaker in it is a TV. */
    private fun pick(types: Set<DeviceType>): Pair<DeviceType, Kind>? =
        types.sortedWith(compareBy({ !it.metadata.isPrimaryType }, { it !is GoogleDoorbellDevice })).firstNotNullOfOrNull { type -> KINDS[type.factory]?.let { type to it } }

    private fun describe(d: HomeDevice, type: DeviceType, kind: Kind, room: String): Device {
        val power = type.trait(OnOff)
        val heat = type.trait(Thermostat)
        val fan = type.trait(FanControl)
        val colour = type.trait(ColorControl)
        val paint = type.trait(ExtendedColorControl)
        val connected = type.metadata.sourceConnectivity.connectivityState
        return Device(
            id = d.id.id, name = d.name, room = room, kind = kind,
            // Some never say, and those are worth a try.
            online = connected != ConnectivityState.OFFLINE,
            on = if (heat != null) heat.systemMode?.let { it != ThermostatTrait.SystemModeEnum.Off }
                else power?.onOff ?: fan?.fanMode?.let { it != FanControlTrait.FanModeEnum.Off },
            level = when (kind) {
                Kind.TV, Kind.SPEAKER -> type.trait(Volume)?.currentVolumePercent?.toInt()
                Kind.FAN -> (fan?.percentSetting ?: fan?.percentCurrent)?.toInt()
                else -> type.trait(LevelControl)?.currentLevel?.let { (it.toInt() * 100 / FULL.toDouble()).roundToInt().coerceIn(0, 100) }
            },
            whites = colour?.colorTemperatureMireds != null,
            colours = paint != null,
            shade = shade(colour, paint),
            target = heat?.run { if (systemMode == ThermostatTrait.SystemModeEnum.Cool) occupiedCoolingSetpoint else occupiedHeatingSetpoint }?.let { it / 100.0 },
            current = (heat?.localTemperature ?: type.trait(TemperatureMeasurement)?.measuredValue)?.let { it / 100.0 },
        )
    }

    private fun shade(colour: ColorControl?, paint: ExtendedColorControl?): Shade? {
        val mireds = colour?.colorTemperatureMireds?.toInt()?.takeIf { it > 0 }
        val hue = paint?.currentHue
        if (hue != null && (paint.currentSaturation ?: 0f) > 0.3f) return Shade.entries.filter { it.hue != null }.minByOrNull { s -> abs(s.hue!! - hue).let { minOf(it, 360 - it) } }
        return mireds?.let { m -> Shade.entries.filter { it.kelvin != null }.minByOrNull { abs(it.kelvin!! - 1_000_000 / m) } }
    }

    override fun attach(activity: ComponentActivity) = client.registerActivityResultCallerForPermissions(activity)

    override suspend fun connect(): String? = try {
        val result = client.requestPermissions(forcePermissionFlow = ForcePermissionFlow.FORCE_LAUNCH)
        if (result.status == PermissionsResultStatus.ERROR) Log.w(TAG, "Couldn't connect: ${result.errorMessage}")
        if (result.status == PermissionsResultStatus.ERROR) "Google couldn’t connect to your home. Try again in a moment." else null
    } catch (e: HomeException) {
        Log.w(TAG, "Couldn't connect", e)
        "Google couldn’t connect to your home. Try again in a moment."
    }

    /** Doorbells say they were pressed in one of two ways, depending on the model. */
    override val rings: Flow<String> = bells.distinctUntilChangedBy { it.keys }.flatMapLatest { bells ->
        bells.map { (id, type) ->
            merge(type.events(DoorbellPress.DoorbellPressedEvent), type.events(CameraEventStream.DoorbellEvent))
                // An old one can turn up on connecting.
                .filter { abs(System.currentTimeMillis() - it.timestamp.toEpochMilli()) < FRESH_MS }.map { id }
                .retryWhen { e, _ -> Log.w(TAG, "Can't hear the doorbell", e); delay(60_000); true }
        }.merge()
    }

    private suspend fun <T> view(id: String, what: String, use: suspend (WebRtcLiveView) -> T): T? = withContext(Dispatchers.IO) {
        val view = views[id] ?: return@withContext null.also { Log.w(TAG, "That camera has no live view") }
        try { use(view) } catch (e: HomeException) { Log.w(TAG, "Couldn't $what", e); null }
    }

    override suspend fun watch(id: String, offer: String) = view(id, "watch") { v ->
        v.startLiveView(offer).let { HomeLink.Live(it.answerSdp, it.mediaSessionId, it.liveSessionDurationSeconds.toInt()) }
    }
    override suspend fun watchLonger(id: String, session: String) = view(id, "keep watching") { it.extendLiveView(session).liveSessionDurationSeconds.toInt() }
    override suspend fun stopWatching(id: String, session: String) { view(id, "stop watching") { it.stopLiveView(session) } }
    override fun talks(id: String) = true
    override suspend fun talk(id: String, session: String, on: Boolean) = view(id, "talk") { if (on) it.startTalkback(session) else it.stopTalkback(session); true } ?: false

    override suspend fun change(id: String, change: Change): Boolean = withContext(Dispatchers.IO) {
        val type = types[id] ?: return@withContext false
        try { send(type, change) } catch (e: HomeException) { Log.w(TAG, "It didn't take $change", e); false }
    }

    /** Returns false if it turns out not to be something it can do. */
    private suspend fun send(type: DeviceType, change: Change): Boolean {
        val heat = type.trait(Thermostat)
        val fan = type.trait(FanControl)
        when (change) {
            is Change.Power -> {
                val power = type.trait(OnOff)
                if (heat != null) heat.update { setSystemMode(if (change.on) ThermostatTrait.SystemModeEnum.Heat else ThermostatTrait.SystemModeEnum.Off) }
                else if (power != null) { if (change.on) power.on() else power.off() }
                else (fan ?: return false).update { setFanMode(if (change.on) FanControlTrait.FanModeEnum.On else FanControlTrait.FanModeEnum.Off) }
            }
            is Change.Level -> {
                val volume = type.trait(Volume)
                if (volume != null) volume.moveToVolume(change.percent.toUByte())
                else if (fan != null) fan.update { setPercentSetting(change.percent.toUByte()) }
                else (type.trait(LevelControl) ?: return false).moveToLevelWithOnOff(
                    (change.percent * FULL / 100).toUByte(), null, LevelControlTrait.OptionsBitmap(), LevelControlTrait.OptionsBitmap())
            }
            is Change.Target -> {
                heat ?: return false
                // It won't take a temperature while it's off.
                if (heat.systemMode == ThermostatTrait.SystemModeEnum.Off) heat.update { setSystemMode(ThermostatTrait.SystemModeEnum.Heat) }
                val hundredths = (change.celsius * 100).roundToInt().toShort()
                heat.update { if (heat.systemMode == ThermostatTrait.SystemModeEnum.Cool) setOccupiedCoolingSetpoint(hundredths) else setOccupiedHeatingSetpoint(hundredths) }
            }
            is Change.Paint -> {
                // Asking for a colour means wanting to see it.
                type.trait(OnOff)?.let { if (it.onOff == false) it.on() }
                val kelvin = change.shade.kelvin
                val white = type.trait(ColorControl)
                val paint = type.trait(ExtendedColorControl)
                if (kelvin != null && white != null) white.moveToColorTemperature(
                    (1_000_000 / kelvin).toUShort(), 0u, ColorControlTrait.OptionsBitmap(), ColorControlTrait.OptionsBitmap())
                else (paint ?: return false).moveToColorHsv((change.shade.hue ?: 40).toFloat(), if (kelvin != null) 0.1f else change.shade.saturation / 100f, 1f)
            }
            is Change.Step, is Change.Number -> return false
        }
        return true
    }

    private companion object {
        const val TAG = "GoogleHome"
        const val FULL = 254
        const val FRESH_MS = 60_000L
    }
}
