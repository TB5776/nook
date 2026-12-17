package app.nook.ui

import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.nook.MainActivity
import app.nook.NookApp
import app.nook.R
import app.nook.data.Doorbell
import app.nook.data.NightWhen
import app.nook.home.HomeLink
import app.nook.home.NestAccount
import app.nook.data.Shelf
import app.nook.data.ThemeChoice
import app.nook.data.Updater
import app.nook.music.MusicApps
import app.nook.music.MusicListener
import app.nook.music.PlayPresser
import app.nook.voice.GoogleVoice
import app.nook.voice.Voice
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalTime

enum class Section(val title: String) { DISPLAY("Display"), ALARMS("Alarms and night"), ASSISTANT("Assistant"), MUSIC("Music"), LAUNCHER("Launcher"), WEB("Web app"), DEVICE("Device") }

@Composable
fun SettingsScreen(app: NookApp, start: Section, onPreviewVoice: () -> Unit, onFaces: () -> Unit, onPickPhotos: () -> Unit, onDone: () -> Unit) {
    val prefs by app.settings.values.collectAsState()
    var section by remember { mutableStateOf(start) }
    // Kept here rather than in their sections, so switching section doesn't lose what's been typed.
    var key by remember { mutableStateOf(prefs.geminiKey) }
    // Saved on leaving as well, so closing with Back or Home doesn't lose a typed key.
    DisposableEffect(Unit) { onDispose { app.settings.change { it.copy(geminiKey = key.trim()) } } }

    Row(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches().imePadding()) {
        // A share of the width rather than a fixed one, so the content keeps room when the size slider is turned up.
        Column(Modifier.fillMaxWidth(0.3f).widthIn(max = 292.dp).fillMaxHeight().padding(start = 28.dp, top = 36.dp).selectableGroup(), Arrangement.spacedBy(8.dp)) {
            PanelTitle("Settings", Modifier.padding(start = 20.dp, top = 8.dp, bottom = 20.dp))
            Section.entries.forEach {
                val chosen = it == section
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp)).background(if (chosen) Palette.Raised else Palette.Ground)
                        .selectable(chosen, role = Role.Tab) { section = it }.padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text(it.title, fontSize = 20.sp, fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal) }
            }
        }
        Column(Modifier.weight(1f).padding(start = 48.dp, end = 40.dp, top = 36.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Text(section.title, Modifier.weight(1f), fontFamily = DisplayFont, fontSize = 30.sp, fontWeight = FontWeight.Medium)
                Button(onDone, Modifier.height(56.dp)) { Text("Done", fontSize = 18.sp) }
            }
            if (section == Section.LAUNCHER) LauncherApps(app)
            else key(section) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp).widthIn(max = 760.dp), Arrangement.spacedBy(32.dp)) {
                    when (section) {
                        Section.DISPLAY -> Display(app, onFaces, onPickPhotos)
                        Section.ASSISTANT -> AssistantSection(app, key, { key = it }, onPreviewVoice)
                        Section.ALARMS -> AlarmsSection(app)
                        Section.MUSIC -> Music(app)
                        Section.WEB -> WebApp(app)
                        Section.DEVICE -> Device(app)
                        Section.LAUNCHER -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun Display(app: NookApp, onFaces: () -> Unit, onPickPhotos: () -> Unit) {
    val prefs by app.settings.values.collectAsState()
    // Follows the finger while dragging and applies on letting go, so the screen doesn't resize under the thumb.
    var size by remember(prefs.uiScale) { mutableFloatStateOf(prefs.uiScale) }
    Field("Size", "Make text and buttons bigger or smaller. It changes when you let go.") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SizeBar(size, UI_SCALES, onDone = { app.settings.change { it.copy(uiScale = Math.round(size * 20) / 20f) } }) { size = it }
            if (prefs.uiScale != 1f) TextButton({ app.settings.change { it.copy(uiScale = 1f) } }, Modifier.height(48.dp)) {
                Text("Reset to automatic", fontSize = 18.sp)
            }
        }
    }
    Field("Theme", "Automatic is light by day and dark after sunset") {
        Choices(ThemeChoice.entries, prefs.theme, { it.label }) { choice -> app.settings.change { it.copy(theme = choice) } }
    }
    Field("Clock face", "Change the face, and the size, position and details of the clock. You can also hold down on the clock.") {
        FilledTonalButton(onFaces, Modifier.height(56.dp)) { Text("Customise clock", fontSize = 18.sp) }
    }
    Field("Background photos", if (prefs.photos.isEmpty()) "None chosen, so a drawn scene is shown" else "${prefs.photos.size} chosen, changing every ten minutes.") {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FilledTonalButton(onPickPhotos, Modifier.height(56.dp)) { Text("Choose photos", fontSize = 18.sp) }
            if (prefs.photos.isNotEmpty()) TextButton({ app.settings.change { it.copy(photos = emptyList()) } }, Modifier.height(56.dp)) { Text("Remove all", fontSize = 18.sp) }
        }
    }
    val scope = rememberCoroutineScope()
    var city by remember { mutableStateOf(prefs.city) }
    var note by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    fun save() {
        if (looking || city.isBlank()) return
        looking = true
        scope.launch {
            note = try { app.weather.setCity(city)?.let { "Showing weather for $it" } ?: "No place found called $city" }
            catch (_: IOException) { "Couldn't look that up. Check the internet connection." }
            looking = false
        }
    }
    Field("Town or city", note ?: "Used for local radio and the weather, which comes from Open-Meteo.com.") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(city, { city = it }, Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { save() })
            FilledTonalButton(::save, Modifier.height(56.dp), enabled = !looking && city.isNotBlank()) { Text(if (looking) "Looking" else "Set town", fontSize = 18.sp) }
        }
    }
}

@Composable
private fun AlarmsSection(app: NookApp) {
    val prefs by app.settings.values.collectAsState()
    Field("Snooze", "How long it lasts when you tap Snooze or say “Hey Nook, snooze”.") {
        Choices(listOf(5, 9, 10, 15, 20), prefs.snoozeMinutes, { "$it min" }) { n -> app.settings.change { it.copy(snoozeMinutes = n) } }
    }
    Field("Sunrise", "The screen slowly brightens before a morning alarm. You can switch it off for just one alarm too.") {
        Choices(listOf(0, 10, 20, 30), prefs.sunriseMinutes, { if (it == 0) "Off" else "$it min" }) { n -> app.settings.change { it.copy(sunriseMinutes = n) } }
    }
    Field("Alarm volume", "Alarms start quietly and take a minute to get this loud. Timers use it too.") {
        val (volume, setVolume) = rememberVolume(AudioManager.STREAM_ALARM)
        BarSlider("Alarm volume", R.drawable.ic_volume, volume, onChange = setVolume)
    }
    Field("Night clock", "A dim red clock for the dark. Say “good night” to switch to it early.") {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Choices(NightWhen.entries.filter { it != NightWhen.DARK || app.night.sensesLight }, prefs.night, { it.label }) { choice -> app.settings.change { it.copy(night = choice) } }
            if (prefs.night == NightWhen.TIMES) Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                TimeStep("From", prefs.nightFrom, prefs.clock.twentyFourHour) { t -> app.settings.change { it.copy(nightFrom = t) } }
                TimeStep("Until", prefs.nightTo, prefs.clock.twentyFourHour) { t -> app.settings.change { it.copy(nightTo = t) } }
            }
            if (prefs.night == NightWhen.SUNSET && prefs.city.isEmpty()) Text("Set your town under Display, so Nook knows when the sun sets", fontSize = 18.sp)
        }
    }
    Field("Night brightness", "How bright the night clock is") {
        BarSlider("Night brightness", R.drawable.ic_brightness, prefs.nightBrightness) { v -> app.settings.change { it.copy(nightBrightness = v) } }
    }
}

@Composable
private fun TimeStep(name: String, time: LocalTime, twentyFourHour: Boolean, onChange: (LocalTime) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.padding(end = 12.dp), color = Palette.Quiet, fontSize = 18.sp)
    FilledTonalIconButton({ onChange(time.minusMinutes(15)) }, Modifier.size(56.dp)) { Text("−", Modifier.semantics { contentDescription = "$name, earlier" }, fontSize = 26.sp) }
    Text(time.show(twentyFourHour), Modifier.width(112.dp), fontSize = 22.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    FilledTonalIconButton({ onChange(time.plusMinutes(15)) }, Modifier.size(56.dp)) { Text("+", Modifier.semantics { contentDescription = "$name, later" }, fontSize = 26.sp) }
}

@Composable
private fun AssistantSection(app: NookApp, key: String, onKey: (String) -> Unit, onPreviewVoice: () -> Unit) {
    val context = LocalContext.current
    val prefs by app.settings.values.collectAsState()
    Field("Microphone", "You can also hold down at the top of the home screen") {
        Toggle(if (prefs.micMuted) "Off" else "Listening for “Hey Nook”", !prefs.micMuted) { on -> app.settings.change { it.copy(micMuted = !on) } }
    }
    val home by app.home.state.collectAsState()
    val google = onReturn { GoogleVoice.installed(context) }
    Field("Voice", "Tap one to hear it. " + if (google) "Google’s are the most natural. They send what Nook says to Google, and Nook uses Jenny when you’re offline."
        else "There are more natural ones if you install Google’s “Speech Recognition & Synthesis” app.") {
        val chosen = Voice.choose(prefs.voice, google)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Voice.Group.entries.filter { google || it == Voice.Group.DEVICE }.forEach { group ->
                Text(group.title, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Choices(Voice.entries.filter { it.group == group }, chosen, { it.label }) { voice ->
                    app.settings.change { it.copy(voice = voice.id) }
                    onPreviewVoice()
                }
            }
        }
    }
    Field("Keep listening after a reply", "Carry on talking without saying “Hey Nook” again. Say “that’s all” to finish.") {
        Choices(listOf(0, 4, 6, 10), prefs.followUpSeconds, { if (it == 0) "Off" else "$it seconds" }) { seconds ->
            app.settings.change { it.copy(followUpSeconds = seconds) }
        }
    }
    Field("Show over other apps", "Nook, your music and any timers appear at the top of whatever is on screen. Swipe them up to hide them.") {
        val allowed = onReturn { SystemSettings.canDrawOverlays(context) }
        Toggle(if (!allowed) "Needs Android’s permission" else if (prefs.showOverApps) "On" else "Off", prefs.showOverApps && allowed) { on ->
            app.settings.change { it.copy(showOverApps = on) }
            if (on && !allowed) open(context, Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        }
    }
    if (home is HomeLink.State.Ready) Field("Google Home", "Change which devices Nook can use. Google doesn’t offer cameras or doorbells here.") {
        val scope = rememberCoroutineScope()
        var problem by remember { mutableStateOf<String?>(null) }
        FilledTonalButton({ scope.launch { problem = app.home.connect() } }, Modifier.height(56.dp)) { Text("Choose devices", fontSize = 18.sp) }
        problem?.let { Text(it, Modifier.padding(top = 12.dp), fontSize = 17.sp) }
    }
    NestSetup(app, prefs.nest)
    Field("Doorbell", "What Nook does when somebody rings") {
        Choices(Doorbell.entries, prefs.doorbell, { it.label }) { choice -> app.settings.change { it.copy(doorbell = choice) } }
    }
    Field("Gemini API key", "For open-ended questions. Create a free one at aistudio.google.com. It stays on this device.") {
        OutlinedTextField(key, onKey, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done))
    }
}

@Composable
private fun NestSetup(app: NookApp, saved: NestAccount) {
    val context = LocalContext.current
    val message by app.nest.message.collectAsState()
    val cameras by app.nest.devices.collectAsState()
    Field("Nest cameras", if (saved.signedIn) "Connected through Google’s Device Access" else "Google only shares cameras through its Device Access programme, which costs \$5 once. Copy these from your project there.") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (saved.signedIn) {
                if (cameras.isNotEmpty()) Text(cameras.joinToString { it.name }, fontSize = 18.sp)
            } else {
                Line("Project ID", saved.project) { v -> app.settings.change { it.copy(nest = it.nest.copy(project = v)) } }
                Line("OAuth client ID", saved.client) { v -> app.settings.change { it.copy(nest = it.nest.copy(client = v)) } }
                Line("Client secret", saved.secret, hidden = true) { v -> app.settings.change { it.copy(nest = it.nest.copy(secret = v)) } }
            }
            message?.let { Text(it, fontSize = 17.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton({
                    app.nest.signIn({ url -> open(context, Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
                        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    }
                }, Modifier.height(56.dp)) { Text(if (saved.signedIn) "Sign in again" else "Sign in with Google", fontSize = 18.sp) }
                if (saved.signedIn) OutlinedButton(app.nest::signOut, Modifier.height(56.dp)) { Text("Disconnect", fontSize = 18.sp) }
            }
        }
    }
}

@Composable
private fun Line(label: String, saved: String, hidden: Boolean = false, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(saved) }
    OutlinedTextField(text, { text = it; onChange(it.trim()) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
}

@Composable
private fun Music(app: NookApp) {
    val context = LocalContext.current
    val prefs by app.settings.values.collectAsState()
    val allowed = onReturn { MusicListener.allowed(context) }
    Field("See what’s playing", if (allowed) "Nook can show and control music from your other apps" else "Lets Nook show and control music from your other apps. Android calls this notification access, but Nook never reads your notifications.") {
        FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.height(56.dp)) {
            Text(if (allowed) "Change permission" else "Give permission", fontSize = 18.sp)
        }
    }
    // Looked up again on return, in case they've just installed one.
    val apps = onReturn { MusicApps.installed(context) }
    Field("Default streaming service", if (apps.isEmpty()) "Nothing on this device can play songs by name yet. Install a music app, such as Amazon Music or YouTube Music." else "Plays your music when you don’t say where. For just one song, add “on Spotify”. You can also say “set my default music app to Spotify”.") {
        val picked = apps.firstOrNull { it.packageName == prefs.musicApp }
        fun pick(packageName: String) = app.settings.change { it.copy(musicApp = packageName) }
        if (apps.isNotEmpty()) Column(Modifier.selectableGroup()) {
            ServiceRow("Automatic", "Currently ${MusicApps.default(apps, "")?.label}", null, picked == null) { pick("") }
            apps.forEach { ServiceRow(it.label, null, it.packageName, it == picked) { pick(it.packageName) } }
        }
    }
    if (apps.any { PlayPresser.needed(it.packageName) }) {
        val pressing = onReturn { PlayPresser.allowed(context) }
        Field("Press play in YouTube Music", if (pressing) "Nook starts the top result when you ask for a song or artist" else "YouTube Music only shows search results when Nook asks it to play something. Switch on Nook under Accessibility, and it will press play for you. Nook only uses this in YouTube Music, right after you ask.") {
            FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }, Modifier.height(56.dp)) {
                Text(if (pressing) "Change permission" else "Give permission", fontSize = 18.sp)
            }
        }
    }
    Field("Radio", "Say “play Capital FM” or “show me stations near me”. Stations come from radio-browser.info, and lyrics from lrclib.net.") {
        if (prefs.city.isEmpty()) Text("Set your town under Display to find local stations", fontSize = 18.sp)
        else Text("Finding stations around ${prefs.city}", fontSize = 18.sp)
    }
}

@Composable
private fun ServiceRow(label: String, note: String?, packageName: String?, chosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).selectable(chosen, role = Role.RadioButton, onClick = onChoose).padding(horizontal = 4.dp, vertical = 12.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    if (packageName != null) AppIcon(packageName, Modifier.size(48.dp)) else Spacer(Modifier.size(48.dp))
    Column(Modifier.weight(1f)) {
        Text(label, fontSize = 20.sp, maxLines = 1)
        if (note != null) Text(note, color = Palette.Quiet, fontSize = 17.sp, maxLines = 1)
    }
    RadioButton(chosen, null)
}

/** Signing this Nook in to the web app, where its settings, photos and messages can be managed from a phone. */
@Composable
private fun WebApp(app: NookApp) {
    val cloud by app.cloud.status.collectAsState()
    val scope = rememberCoroutineScope()
    val address = cloud.server.removePrefix("https://")
    if (cloud.server.isEmpty()) {
        Field("Web app", "The web app isn’t online yet. When it is, this is where you sign in.") {}
        return
    }
    if (cloud.email != null) {
        Field("Signed in", "As ${cloud.email}. Open $address on your phone to change this Nook’s settings, add photos and send messages, from anywhere.") {
            var leaving by remember { mutableStateOf<String?>(null) }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton({ scope.launch { leaving = "Signing out\u2026"; leaving = app.cloud.signOut() } }, Modifier.height(56.dp)) { Text("Sign out", fontSize = 18.sp) }
                leaving?.let { Text(it, color = Palette.Quiet, fontSize = 16.sp) }
            }
        }
        Field("Connection", if (cloud.connected) "Connected" else "Not connected right now. Nook keeps trying.") {}
        if (cloud.peers.size > 1) Field("Your Nooks", cloud.peers.joinToString("\n") { p -> if (p.room.isEmpty()) p.name else "${p.name}, ${p.room}" }) {}
        return
    }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Field("Sign in", "Use the account you made at $address. Or open that page on a phone on this Wi‑Fi, and this Nook will ask to join.") {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next), textStyle = LocalTextStyle.current.copy(fontSize = 18.sp))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), textStyle = LocalTextStyle.current.copy(fontSize = 18.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({
                    busy = true
                    problem = null
                    scope.launch {
                        problem = app.cloud.signIn(email, password)
                        if (problem == null) password = ""
                        busy = false
                    }
                }, Modifier.height(56.dp), enabled = !busy && email.isNotBlank() && password.isNotEmpty()) { Text(if (busy) "Signing in\u2026" else "Sign in", fontSize = 18.sp) }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun Device(app: NookApp) {
    val context = LocalContext.current
    val prefs by app.settings.values.collectAsState()
    val scope = rememberCoroutineScope()
    val updater = app.updater
    var status by remember { mutableStateOf<String?>(null) }
    val canInstall = onReturn { updater.mayInstall() }
    // Android answers a while after it's handed the update; if it turns it down, say why instead of "Installing…".
    val failure by Updater.failure.collectAsState()
    LaunchedEffect(failure) { failure?.let { status = it } }
    Field("Updates", "Nook is version ${updater.versionName}. It can keep itself up to date from the web.") {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth().widthIn(max = 520.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Update automatically over Wi\u2011Fi", fontSize = 18.sp)
                Switch(prefs.autoUpdate, { on -> app.settings.change { it.copy(autoUpdate = on) } })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton({
                    if (!canInstall) open(context, Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    else scope.launch {
                        status = "Checking\u2026"
                        status = when (val r = updater.update(auto = false) { step -> status = step }) {
                            is Updater.Result.UpToDate -> "You\u2019re on the latest version"
                            is Updater.Result.Installing -> "Installing version ${r.release.versionName}\u2026"
                            is Updater.Result.NeedsPermission -> "Allow Nook to install apps first"
                            is Updater.Result.Offline -> "Couldn\u2019t reach the updates. Try again when you\u2019re online."
                            is Updater.Result.NoSource -> "No update source is set yet"
                            is Updater.Result.NoSpace -> "Nook needs about ${(r.short / 1_000_000).coerceAtLeast(1)} MB more free space to update"
                        }
                    }
                }, Modifier.height(56.dp)) { Text(if (canInstall) "Check now" else "Allow installing", fontSize = 18.sp) }
                status?.let { Text(it, color = Palette.Quiet, fontSize = 16.sp) }
            }
        }
    }
    val canDim = onReturn { SystemSettings.System.canWrite(context) }
    Field("Brightness", if (canDim) "The brightness slider changes the whole device" else "The brightness slider only changes Nook. Give permission to let it change every app.") {
        FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))) }, Modifier.height(56.dp)) {
            Text(if (canDim) "Change permission" else "Give permission", fontSize = 18.sp)
        }
    }
    Field("Digital assistant", "Make Nook the assistant so it starts with the device and opens from the assistant gesture.") {
        FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_VOICE_INPUT_SETTINGS)) }, Modifier.height(56.dp)) { Text("Choose assistant", fontSize = 18.sp) }
    }
    Field("Home app", "Make Nook what you see when you press Home") {
        FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_HOME_SETTINGS)) }, Modifier.height(56.dp)) { Text("Choose home app", fontSize = 18.sp) }
    }
    Field("Everything else", "Wi-Fi, Bluetooth, updates and installed apps") {
        FilledTonalButton({ open(context, Intent(SystemSettings.ACTION_SETTINGS)) }, Modifier.height(56.dp)) { Text("Android settings", fontSize = 18.sp) }
    }
}

@Composable
private fun LauncherApps(app: NookApp) {
    val prefs by app.settings.values.collectAsState()
    val others = rememberInstalledApps()?.filter { it.shelf == Shelf.OTHER } ?: return
    LazyColumn(contentPadding = PaddingValues(vertical = 20.dp)) {
        item {
            Text("Audio and video apps are always in the launcher. Switch on any others you want there.", Modifier.padding(bottom = 12.dp), color = Palette.Quiet, fontSize = 18.sp)
        }
        items(others, key = { it.packageName }) { other ->
            val on = other.packageName in prefs.launcherApps
            Row(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).toggleable(on, role = Role.Switch) { add ->
                    app.settings.change { it.copy(launcherApps = if (add) it.launcherApps + other.packageName else it.launcherApps - other.packageName) }
                }.padding(horizontal = 4.dp, vertical = 12.dp),
                Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
            ) {
                AppIcon(other.packageName, Modifier.size(48.dp))
                Text(other.label, Modifier.weight(1f), fontSize = 20.sp, maxLines = 1)
                Switch(on, null)
            }
        }
    }
}

/** Something that can change outside Nook, such as a permission, so it's checked again each time the user comes back. */
@Composable
private fun <T> onReturn(check: () -> T): T {
    var value by remember { mutableStateOf(check()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { value = check() }
    return value
}

@Composable
private fun Field(title: String, note: String, content: @Composable () -> Unit) = Column {
    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Text(note, color = Palette.Quiet, fontSize = 17.sp)
    Spacer(Modifier.height(12.dp))
    content()
}
