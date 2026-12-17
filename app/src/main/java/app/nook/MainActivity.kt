package app.nook

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings as SystemSettings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.nook.data.Item
import app.nook.data.ThemeChoice
import app.nook.ui.*
import app.nook.ui.faces.FaceData
import app.nook.ui.faces.Faces
import app.nook.ui.faces.NightFace
import app.nook.ui.faces.shortTime
import app.nook.ui.faces.PhotoFace
import app.nook.voice.NookService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

private enum class Sheet { NONE, FACES, SETTINGS, PLAYER, STATIONS, TIMER, ALARMS, MORNING, DAWN, ALARM, CAMERA }

/** The home screen: clock face, pill, and whatever has been swiped or spoken up over them. */
class MainActivity : ComponentActivity() {
    private val nook get() = application as NookApp
    private var service by mutableStateOf<NookService.Local?>(null)
    private var sheet by mutableStateOf(Sheet.NONE)
    /** The timer to show on its screen. */
    private var timer by mutableStateOf<Long?>(null)
    private var section by mutableStateOf(Section.DISPLAY)
    /** Counts presses of the Home button, so the panels know to close. */
    private var homePresses by mutableIntStateOf(0)
    private var askedForMic = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { service = binder as NookService.Local }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        service?.refreshMicrophone()
        // After "don't ask again" Android stops showing the dialog, so go to the settings page instead.
        if (!granted && askedForMic && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        askedForMic = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nook.home.attach(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (savedInstanceState == null) asked(intent)?.let { sheet = sheetFor(it) }
        // An alarm, or somebody at the door, has to be seen without unlocking anything.
        lifecycleScope.launch { combine(nook.alarms.all, nook.cameras.watching) { all, camera -> all.any { it.ringing } || camera?.rang == true }.distinctUntilChanged().collect(::setShowWhenLocked) }
        setContent { Home() }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onStart() {
        super.onStart()
        nook.homeVisible.value = true
        nook.opened = null
        NookService.start(this)
        bindService(Intent(this, NookService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    override fun onResume() {
        super.onResume()
        stayOpaque()
        // The permission may have been changed in Android's settings.
        service?.refreshMicrophone()
    }

    override fun onStop() {
        nook.homeVisible.value = false
        unbindService(connection)
        service = null
        super.onStop()
    }

    private fun sheetFor(show: Show) = when (show) {
        Show.STATIONS -> Sheet.STATIONS
        Show.PLAYER -> Sheet.PLAYER
        Show.TIMER -> Sheet.TIMER
        Show.ALARMS -> Sheet.ALARMS
        Show.MORNING -> Sheet.MORNING
    }
    private fun asked(intent: Intent) = intent.getStringExtra(SHOW)?.let { name -> Show.entries.firstOrNull { it.name == name } }

    /** The Home button was pressed while we were already here, or music started and wants its screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Debug builds only: pretend Android has made the screen see-through, to try the guard below.
        // adb shell am start -n app.nook/.MainActivity --ez seeThrough true
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && intent.getBooleanExtra("seeThrough", false)) {
            // After a second, since Android resumes Nook right after this, and resuming puts it right.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.decorView.postDelayed({ setTranslucent(true) }, 1_000)
            return
        }
        // Home pressed while Android already counts Nook as on screen comes here, not to onResume.
        stayOpaque()
        sheet = asked(intent)?.let(::sheetFor) ?: Sheet.NONE
        if (intent.hasExtra(TIMER)) timer = intent.getLongExtra(TIMER, 0)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) nook.cameras.close()
        homePresses++
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    @Composable
    private fun Home() {
        val prefs by nook.settings.values.collectAsState()
        val weather by nook.weather.weather.collectAsState()
        val conversation by nook.conversation.collectAsState()
        val mic by nook.mic.collectAsState()
        val items by nook.schedule.items.collectAsState()
        val haptics = LocalHapticFeedback.current
        // Checked every second so the minute turns over on time, but only redraws when it changes.
        val now by produceState(minute()) {
            while (true) { value = minute(); delay(1_000 - System.currentTimeMillis() % 1_000) }
        }
        val night by nook.night.on.collectAsState()
        val camera by nook.cameras.watching.collectAsState()
        val alarms by nook.alarms.all.collectAsState()
        val dark = night || when (prefs.theme) {
            ThemeChoice.LIGHT -> false
            ThemeChoice.DARK -> true
            // Until the weather says when the sun sets, guess.
            ThemeChoice.AUTO -> weather?.let { !it.isDay } ?: (now.hour !in 7..18)
        }
        val nextAlarm = alarms.filter { it.on && !it.ringing }.mapNotNull { it.next() }.minOrNull()
            ?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), java.time.ZoneId.systemDefault()) }
            ?.takeIf { ChronoUnit.MINUTES.between(now, it) in 0 until 24 * 60 }
        val cloud by nook.cloud.status.collectAsState()
        val data = FaceData(now, weather, prefs.city, prefs.photos + cloud.photos, prefs.clock, dark, nextAlarm = nextAlarm)
        val panels = rememberPanelState()
        val island = remember { mutableStateOf<String?>(null) }
        val askForCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
                startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                uris.forEach { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                nook.settings.change { it.copy(photos = uris.map(Uri::toString), face = PhotoFace.id) }
            }
        }
        fun show(which: Sheet) { panels.close(); sheet = which }
        fun settings(at: Section) { section = at; show(Sheet.SETTINGS) }

        LaunchedEffect(homePresses) { panels.close() }
        LaunchedEffect(Unit) { nook.show.collect { show(sheetFor(it)) } }
        LaunchedEffect(Unit) {
            var known = nook.schedule.items.value.map { it.id }.toSet()
            nook.schedule.items.collect { all ->
                val new = all.lastOrNull { it.kind == Item.Kind.TIMER && it.id !in known }
                known = all.map { it.id }.toSet()
                // One set from inside another app stays in the corner there.
                if (new != null && nook.homeVisible.value) { timer = new.id; show(Sheet.TIMER) }
            }
        }
        val timers = items.filter { it.kind == Item.Kind.TIMER }
        val ringing = timers.any { it.ringing }
        // A finished timer goes over everything, and whatever was open is still there afterwards.
        val alarm = alarms.filter { it.ringing }
        val rising = remember(alarms, now, prefs.sunriseMinutes) { alarms.firstOrNull { (it.dawn(prefs.sunriseMinutes) ?: Long.MAX_VALUE) <= System.currentTimeMillis() } }
        // The sunrise that was tapped away, so it doesn't come straight back.
        var closed by remember { mutableStateOf<Long?>(null) }
        val dawning = rising?.takeIf { it.next() != closed }
        val top = if (alarm.isNotEmpty()) Sheet.ALARM else if (ringing) Sheet.TIMER else if (camera != null) Sheet.CAMERA else if (sheet == Sheet.NONE && panels.panel == null && dawning != null) Sheet.DAWN else if (sheet == Sheet.TIMER && timers.isEmpty()) Sheet.NONE else sheet
        LaunchedEffect(top) { if (top == Sheet.NONE) sheet = Sheet.NONE }
        // Only the clock itself is dim at night. Anything that's been opened has to be readable.
        val resting = night && top == Sheet.NONE && panels.panel == null && conversation.phase == Phase.IDLE
        LaunchedEffect(prefs.brightness, prefs.nightBrightness, prefs.sunriseMinutes, resting, night, top, dawning) {
            val usual = prefs.brightness ?: if (night) EVENING else null
            fun shine(slider: Float?) {
                window.attributes = window.attributes.apply { screenBrightness = slider?.let(::toLevel) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            }
            if (top == Sheet.DAWN && dawning != null) {
                val due = dawning.next() ?: return@LaunchedEffect
                val length = prefs.sunriseMinutes * 60_000f
                while (true) { shine((1f - (due - System.currentTimeMillis()) / length).coerceIn(0f, 1f)); delay(1_000) }
            } else shine(if (resting) prefs.nightBrightness else if (top == Sheet.ALARM && alarm.any { it.sunrise && it.time.hour in 4..10 } && prefs.sunriseMinutes > 0) 1f else usual)
        }
        // A launcher has nowhere to go back to, so Back only ever closes what's on top.
        BackHandler {
            when {
                conversation.phase != Phase.IDLE -> service?.assistant?.dismiss()
                alarm.isNotEmpty() -> service?.assistant?.snoozeAlarm()
                top == Sheet.CAMERA -> nook.cameras.close()
                top == Sheet.DAWN -> closed = dawning?.next()
                ringing -> timers.filter { it.ringing }.forEach { service?.assistant?.dismissItem(it.id) }
                sheet != Sheet.NONE -> sheet = Sheet.NONE
                else -> panels.close()
            }
        }

        NookTheme(dark, prefs.uiScale) { Box(Modifier.fillMaxSize()) {
            Crossfade(night, Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        // With the island opened out, the first tap only folds it up.
                        onTap = { if (island.value != null) island.value = null else service?.assistant?.listen() },
                        onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); sheet = Sheet.FACES },
                    )
                }
                .pullsPanels(panels)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Talk to Nook") { service?.assistant?.listen(); true },
                        CustomAccessibilityAction("Change clock face") { sheet = Sheet.FACES; true },
                        CustomAccessibilityAction("Show quick settings") { panels.open(Panel.QUICK); true },
                        CustomAccessibilityAction("Show smart home") { panels.open(Panel.HOME); true },
                        CustomAccessibilityAction("Show apps") { panels.open(Panel.LAUNCHER); true },
                    )
                }, tween(1_200), label = "night") { atNight ->
                if (atNight) {
                    val next = remember(alarms, now) { alarms.filter { it.on && !it.ringing }.minByOrNull { it.next()!! } }
                    // One that's days away isn't what anybody is checking for at night.
                    val soon = next?.next()?.takeIf { it - System.currentTimeMillis() < 24 * 3_600_000L }
                    NightFace(data, soon?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), java.time.ZoneId.systemDefault()).toLocalTime().show(prefs.clock.twentyFourHour) }, Modifier.fillMaxSize())
                } else Faces.byId(prefs.face).Draw(data, Modifier.fillMaxSize())
            }

            LaunchedEffect(top, panels.panel) { if (top != Sheet.NONE || panels.panel != null) island.value = null }
            if (top == Sheet.NONE && panels.panel != Panel.QUICK) {
                val music by nook.player.now.collectAsState()
                val mute = { nook.settings.change { it.copy(micMuted = !it.micMuted) } }
                // There's always somewhere to hold down to mute, even with nothing to show.
                Box(
                    Modifier.align(Alignment.TopCenter).pullsPanels(panels).padding(top = 12.dp).widthIn(min = 260.dp).heightIn(min = 56.dp)
                        .pointerInput(Unit) { detectTapGestures(onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); mute() }) }
                        .semantics { contentDescription = "Status"; onLongClick("Mute or unmute the microphone") { mute(); true } },
                    Alignment.TopCenter,
                ) {
                    val snoozed = alarms.mapNotNull { it.snoozedUntil }.minOrNull()?.let { shortTime(it, prefs.clock.twentyFourHour).substringAfter(' ') }
                    val segments = segments(items, music, mic, snoozed)
                    var last by remember { mutableStateOf(segments) }
                    if (segments.isNotEmpty()) last = segments
                    AnimatedVisibility(segments.isNotEmpty(), enter = EnterTransition.None, exit = fadeOut(tween(160)) + scaleOut(tween(200), 0.8f)) {
                        Island(last, IslandActions(
                            nook.player, onPlayer = { sheet = Sheet.PLAYER }, onTimer = { timer = it; sheet = Sheet.TIMER },
                            onPause = { id, paused -> service?.assistant?.pauseItem(id, paused) }, onDismiss = { service?.assistant?.dismissItem(it) },
                            onMute = mute, onFixMic = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }, onAlarms = { sheet = Sheet.ALARMS },
                        ), island, animated = true)
                    }
                }
            }

            Panels(panels,
                quick = {
                    QuickSettings(nook, service?.assistant, dark, onSettings = { settings(Section.DISPLAY) },
                        onMusicSettings = { settings(Section.MUSIC) }, onPlayer = { show(Sheet.PLAYER) }, onStations = { show(Sheet.STATIONS) }, onHome = { panels.open(Panel.HOME) }, onAlarms = { show(Sheet.ALARMS) })
                },
                launcher = { Launcher(prefs.launcherApps, onAddApps = { settings(Section.LAUNCHER) }, onOpened = { nook.opened = it; panels.close() }) },
                home = { HomePage(nook, now) { panels.close() } })

            val rise = with(LocalDensity.current) { 16.dp.roundToPx() }
            AnimatedContent(top, transitionSpec = {
                // The faces zoom by themselves, and take the time they need.
                if (targetState == Sheet.FACES && initialState == Sheet.NONE) EnterTransition.None togetherWith ExitTransition.None using SizeTransform(clip = false)
                else if (targetState == Sheet.NONE && initialState == Sheet.FACES) EnterTransition.None togetherWith ExitTransition.None using SizeTransform(clip = false) { _, _ -> snap(ZOOM_MS) }
                else if (targetState == Sheet.DAWN || initialState == Sheet.DAWN) fadeIn(tween(1_200)) togetherWith fadeOut(tween(1_200)) using null
                // Everything else opens at full size and in one move: a fade and a short rise on Nook's one curve, and
                // closes with a quicker fade. No size animation, so nothing grows out of a corner or gets cut off.
                else if (targetState == Sheet.NONE) EnterTransition.None togetherWith fadeOut(tween(OUT_MS, easing = Settle)) using null
                else (fadeIn(tween(IN_MS, easing = Settle)) + slideInVertically(tween(IN_MS, easing = Settle)) { rise }) togetherWith
                    fadeOut(tween(OUT_MS, easing = Settle)) using null
            }, label = "sheet") { shown ->
                when (shown) {
                    Sheet.NONE -> Unit
                    Sheet.FACES -> FacePicker(data, prefs.face, { look -> nook.settings.change { it.copy(clock = look) } }, { pickPhotos.launch(arrayOf("image/*")) },
                        open = transition.animateFloat({ tween(ZOOM_MS, easing = FastOutSlowInEasing) }, label = "zoom") { if (it == EnterExitState.Visible) 1f else 0f }) { face ->
                        nook.settings.change { it.copy(face = face.id) }
                        sheet = Sheet.NONE
                    }
                    Sheet.PLAYER -> PlayerScreen(nook, onStations = { sheet = Sheet.STATIONS }) { sheet = Sheet.NONE }
                    Sheet.STATIONS -> StationsScreen(nook, onPlaying = { sheet = Sheet.PLAYER }) { sheet = Sheet.NONE }
                    Sheet.TIMER -> TimerScreen(items, timer, { timer = it }, { id, paused -> service?.assistant?.pauseItem(id, paused) },
                        { service?.assistant?.dismissItem(it) }) { sheet = Sheet.NONE }
                    Sheet.ALARMS -> AlarmsScreen(nook, now) { sheet = Sheet.NONE }
                    Sheet.MORNING -> MorningScreen(nook, { askForCalendar.launch(Manifest.permission.READ_CALENDAR) }) { if (sheet == Sheet.MORNING) sheet = Sheet.NONE }
                    Sheet.ALARM -> AlarmScreen(alarm, prefs, { service?.assistant?.snoozeAlarm() }, { service?.assistant?.stopAlarm() })
                    Sheet.DAWN -> {
                        // Kept while it fades into the alarm.
                        val shownAlarm = remember { dawning }
                        if (shownAlarm != null) DawnScreen(shownAlarm, prefs, { service?.assistant?.upEarly() }) { closed = shownAlarm.next() }
                    }
                    Sheet.CAMERA -> {
                        // Kept while it slides away.
                        var last by remember { mutableStateOf(camera) }
                        camera?.let { last = it }
                        last?.let { CameraScreen(it, nook.cameras, nook.settings.values.collectAsState().value.micMuted) }
                    }
                    Sheet.SETTINGS -> SettingsScreen(nook, section, { service?.previewVoice() }, { sheet = Sheet.FACES }, { pickPhotos.launch(arrayOf("image/*")) }) { sheet = Sheet.NONE }
                }
            }
            CloudCards(nook.cloud, Modifier.align(Alignment.TopCenter))
            AssistantSheet(conversation, { service?.assistant?.dismiss() }, Modifier.fillMaxSize())
            CornerRobot(conversation, home = top == Sheet.NONE && panels.panel == null, night = resting, Modifier.align(Alignment.BottomEnd))
            UpdatingScreen(Modifier.fillMaxSize())
        } }
    }

    /**
     * Tells Android that Nook fills the screen. On Android 11 it can be left thinking the home screen is see-through
     * (seen after the recent-apps gesture and an update's install box); since the home screen always sits underneath
     * other apps, the last one then stays on screen over Nook whenever Home is pressed. This puts it right each time.
     */
    private fun stayOpaque() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(false)
    }

    private fun minute() = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

    companion object {
        private const val ZOOM_MS = 420
        /** How long a panel takes to open and to close. */
        private const val IN_MS = 240
        private const val OUT_MS = 160
        /** For anything opened in the middle of the night, on the slider's scale. */
        private const val EVENING = 0.45f
        /** Names the [Show] to open on. */
        const val SHOW = "show"
        /** The id of the timer, for [Show.TIMER]. */
        const val TIMER = "timer"
    }
}
