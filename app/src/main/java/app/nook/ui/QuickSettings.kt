package app.nook.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.R
import app.nook.music.MusicListener
import app.nook.data.Item
import app.nook.data.ThemeChoice
import app.nook.ui.faces.shortTime
import app.nook.voice.Assistant
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Page { MAIN, MUSIC, TIMERS }

/** The panel pulled down over the clock. Tiles open in place, so the clock never goes away. */
@Composable
fun QuickSettings(app: NookApp, assistant: Assistant?, dark: Boolean, onSettings: () -> Unit, onMusicSettings: () -> Unit, onPlayer: () -> Unit, onStations: () -> Unit, onHome: () -> Unit, onAlarms: () -> Unit) {
    var page by remember { mutableStateOf(Page.MAIN) }
    AnimatedContent(page, Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, top = 36.dp), label = "quick settings",
        transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) }) { shown ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
            when (shown) {
                Page.MAIN -> Main(app, dark, onSettings, onHome) { page = it }
                Page.MUSIC -> { Heading("Music") { page = Page.MAIN }; Music(app, onPlayer, onStations, onMusicSettings) }
                Page.TIMERS -> { Heading("Alarms and timers") { page = Page.MAIN }; Timers(app, assistant, onAlarms) }
            }
        }
    }
}

@Composable
private fun Main(app: NookApp, dark: Boolean, onSettings: () -> Unit, onHome: () -> Unit, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        PanelTitle("Quick settings", Modifier.weight(1f))
        FilledTonalButton({ app.settings.change { it.copy(theme = if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK) } }, Modifier.height(56.dp)) {
            Text(if (dark) "Light mode" else "Dark mode", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        FilledTonalButton(onSettings, Modifier.height(56.dp)) {
            Icon(painterResource(R.drawable.ic_settings), null, Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Text("Open settings", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        Tile(R.drawable.ic_music, "Music", Modifier.weight(1f)) { onPage(Page.MUSIC) }
        Tile(R.drawable.ic_bulb, "Smart home", Modifier.weight(1f)) { onHome() }
        Tile(R.drawable.ic_clock, "Alarms and timers", Modifier.weight(1f)) { onPage(Page.TIMERS) }
        Tile(R.drawable.ic_calendar, "Calendar", Modifier.weight(1f)) {
            note = if (open(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))) null
            else "There’s no calendar app on this device."
        }
    }
    note?.let { Text(it, color = Palette.Quiet, fontSize = 18.sp) }
    val (brightness, setBrightness) = rememberBrightness(app)
    BarSlider("Brightness", R.drawable.ic_brightness, brightness, R.drawable.ic_brightness, onChange = setBrightness)
    val (volume, setVolume) = rememberVolume()
    BarSlider("Volume", R.drawable.ic_volume, volume, onChange = setVolume)
}

@Composable
private fun Tile(icon: Int, label: String, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.height(88.dp).clip(RoundedCornerShape(24.dp)).background(Palette.Raised).clickable(onClick = onClick).padding(horizontal = 22.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, Modifier.size(34.dp), tint = Palette.Accent)
    Text(label, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Heading(text: String, onBack: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    IconButton(onBack, Modifier.offset(x = (-16).dp).size(56.dp)) { Icon(painterResource(R.drawable.ic_back), "Back", Modifier.size(30.dp)) }
    PanelTitle(text, Modifier.offset(x = (-16).dp))
}

@Composable
private fun Music(app: NookApp, onPlayer: () -> Unit, onStations: () -> Unit, onMusicSettings: () -> Unit) {
    val context = LocalContext.current
    val playing by app.player.now.collectAsState()
    Row(Modifier.fillMaxWidth().heightIn(min = 92.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        val now = playing
        if (now == null) {
            val allowed = remember { MusicListener.allowed(context) }
            Text(if (allowed) "Nothing is playing. Try “Hey Nook, play some jazz”." else "To show and control music from other apps, Nook needs your permission.",
                Modifier.weight(1f), color = Palette.Quiet, fontSize = 20.sp, lineHeight = 27.sp)
            if (!allowed) FilledTonalButton(onMusicSettings, Modifier.height(56.dp)) { Text("Music settings", fontSize = 18.sp) }
        } else {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Open player", onClick = onPlayer), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                Cover(now.art, Modifier.size(88.dp).clip(RoundedCornerShape(16.dp)))
                Column {
                    Text(now.title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(now.artist.ifEmpty { now.source }, color = Palette.Quiet, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Transport(now, app.player, 76)
        }
        FilledTonalButton(onStations, Modifier.height(56.dp)) { Text("Radio stations", fontSize = 18.sp) }
    }
    val (volume, setVolume) = rememberVolume()
    BarSlider("Volume", R.drawable.ic_volume, volume, onChange = setVolume)
}

@Composable
private fun Timers(app: NookApp, assistant: Assistant?, onAlarms: () -> Unit) {
    val alarms by app.alarms.all.collectAsState()
    val items by app.schedule.items.collectAsState()
    val prefs by app.settings.values.collectAsState()
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1_000 - value % 1_000) } }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val next = alarms.filter { it.on && !it.ringing }.mapNotNull { it.next() }.minOrNull()
        Text(if (next == null) "No alarms set" else "Next alarm ${shortTime(next, prefs.clock.twentyFourHour)}", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Button(onAlarms, Modifier.height(56.dp)) { Text("Alarms", fontSize = 18.sp) }
    }
    Text("Start a timer", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        listOf(1, 3, 5, 10, 15, 30, 60).forEach { minutes ->
            FilledTonalButton({
                val length = minutes * 60_000L
                app.schedule.add(Item.Kind.TIMER, "", System.currentTimeMillis() + length, length)
            }, Modifier.weight(1f).height(60.dp), contentPadding = PaddingValues(0.dp)) {
                Text(if (minutes == 60) "1 hour" else "$minutes min", fontSize = 18.sp)
            }
        }
    }
    if (items.isEmpty()) Text("No timers or reminders set. You can also say “Hey Nook, set a ten minute pasta timer”.", color = Palette.Quiet, fontSize = 18.sp)
    else Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        items.sortedBy { it.dueAt }.forEach { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Text(item.title(), Modifier.weight(1f), fontSize = 20.sp, maxLines = 1)
                if (item.kind == Item.Kind.TIMER) Remaining(item, now, 24)
                else Text(shortTime(item.dueAt, prefs.clock.twentyFourHour), color = Palette.Accent, fontSize = 20.sp)
                TextButton({ assistant?.dismissItem(item.id) }, Modifier.height(56.dp)) { Text(if (item.ringing) "Stop" else "Cancel", fontSize = 18.sp) }
            }
        }
    }
}

/** Returns false if nothing on the device can handle it. */
internal fun open(context: Context, intent: Intent) =
    try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: ActivityNotFoundException) { false }

@Composable
internal fun rememberVolume(stream: Int = AudioManager.STREAM_MUSIC): Pair<Float, (Float) -> Unit> {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { audio.getStreamMaxVolume(stream).coerceAtLeast(1) }
    fun level() = audio.getStreamVolume(stream)
    var at by remember { mutableFloatStateOf(level().toFloat() / max) }
    // Follows the device's own volume buttons, without fighting the finger over rounding.
    LaunchedEffect(Unit) { while (true) { delay(400); if ((at * max).roundToInt() != level()) at = level().toFloat() / max } }
    return at to { v -> at = v; audio.setStreamVolume(stream, (v * max).roundToInt(), 0) }
}
