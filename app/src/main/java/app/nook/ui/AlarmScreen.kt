package app.nook.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.data.Agenda
import app.nook.data.Alarm
import app.nook.data.Event
import app.nook.data.Preferences
import app.nook.ui.faces.SkyIcon
import app.nook.ui.faces.WeatherFace
import app.nook.ui.faces.show
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** "7:00am", or "07:00" for those who count to 24. */
internal fun LocalTime.show(twentyFourHour: Boolean) =
    if (twentyFourHour) "%d:%02d".format(hour, minute) else "%d:%02d%s".format((hour + 11) % 12 + 1, minute, if (hour < 12) "am" else "pm")

@Composable
private fun clock(): State<LocalDateTime> =
    produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); delay(1_000 - System.currentTimeMillis() % 1_000) } }

/** An alarm going off, in daylight colours if the screen has just been through a sunrise. */
@Composable
fun AlarmScreen(ringing: List<Alarm>, prefs: Preferences, onSnooze: () -> Unit, onStop: () -> Unit) {
    // Keeps the last one up while the screen slides away.
    var last by remember { mutableStateOf<Alarm?>(null) }
    val alarm = ringing.firstOrNull()?.also { last = it } ?: last ?: return
    val sunny = alarm.sunrise && prefs.sunriseMinutes > 0 && alarm.time.hour in 4..10
    val now by clock()
    NookTheme(dark = !sunny) {
        Box(Modifier.fillMaxSize().then(if (sunny) Modifier.sky { 1f } else Modifier.background(Palette.Ground)).blocksTouches()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(alarm.label.ifEmpty { if (now.hour in 4..11) "Good morning" else "Alarm" }.replaceFirstChar(Char::uppercase),
                    Modifier.widthIn(max = 900.dp), fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 44.sp, lineHeight = 54.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.show(if (prefs.clock.twentyFourHour) "H:mm" else "h:mm"), Modifier.padding(top = 12.dp, bottom = 48.dp), style = clockStyle(260.dp, 700, Palette.Ink), softWrap = false)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Button(onSnooze, Modifier.size(400.dp, 108.dp)) { Text("Snooze ${prefs.snoozeMinutes} minutes", fontSize = 28.sp, fontWeight = FontWeight.SemiBold) }
                    FilledTonalButton(onStop, Modifier.size(280.dp, 108.dp)) { Text("Stop", fontSize = 28.sp, fontWeight = FontWeight.SemiBold) }
                }
                Text("Or say “Hey Nook, snooze” or “Hey Nook, stop”", Modifier.padding(top = 24.dp), fontSize = 20.sp)
            }
        }
    }
}

/** The sky over the half hour or so before an alarm: black, then deep red along the bottom, orange, and full daylight. */
private class Dawn(val at: Float, val top: Color, val middle: Color, val bottom: Color)
private val dawns = listOf(
    Dawn(0f, Color.Black, Color.Black, Color(0xFF0A0202)),
    Dawn(0.3f, Color(0xFF0B0714), Color(0xFF2A0D16), Color(0xFF7A1F10)),
    Dawn(0.6f, Color(0xFF3A2A5A), Color(0xFFB4502F), Color(0xFFFF8F40)),
    Dawn(0.8f, Color(0xFF7F8FC4), Color(0xFFFFB877), Color(0xFFFFD08A)),
    Dawn(1f, Color(0xFFA9D2F5), Color(0xFFFFE4B8), Color(0xFFFFF3D2)),
)

private fun Modifier.sky(progress: () -> Float) = drawBehind {
    val p = progress().coerceIn(0f, 1f)
    val next = dawns.indexOfFirst { it.at >= p }.coerceAtLeast(1)
    val a = dawns[next - 1]
    val b = dawns[next]
    val t = (p - a.at) / (b.at - a.at)
    drawRect(Brush.verticalGradient(listOf(lerp(a.top, b.top, t), lerp(a.middle, b.middle, t), lerp(a.bottom, b.bottom, t))))
}

/** Fills the room with light ahead of an alarm. Tap anywhere to put it away, or say you're up already. */
@Composable
fun DawnScreen(alarm: Alarm, prefs: Preferences, onAwake: () -> Unit, onClose: () -> Unit) {
    val now by clock()
    // Held once the alarm goes off, while the screen changes.
    val due = remember(alarm.id) { alarm.next() ?: 0L }
    val start = due - prefs.sunriseMinutes * 60_000L
    val progress = ((now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - start).toFloat() / (due - start)).coerceIn(0f, 1f)
    val ink by animateColorAsState(if (progress < 0.68f) Color(0xFFFFC9A8) else Color(0xFF24140C), tween(4_000), label = "ink")
    Box(Modifier.fillMaxSize().sky { progress }.clickable(null, null, onClickLabel = "Close the sunrise", onClick = onClose)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(now.show(if (prefs.clock.twentyFourHour) "H:mm" else "h:mm"), style = clockStyle(260.dp, 600, ink), softWrap = false)
            Text("Alarm at ${alarm.time.show(prefs.clock.twentyFourHour)}", Modifier.padding(top = 16.dp), color = ink, fontSize = 24.sp, fontWeight = FontWeight.Medium)
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp).height(68.dp).clip(RoundedCornerShape(34.dp)).background(if (progress < 0.68f) Color.Black.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.45f))
            .clickable(onClick = onAwake).padding(horizontal = 36.dp), Alignment.Center) { Text("I’m awake", color = ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** How the day looks: the time, the weather and what's on. */
@Composable
fun MorningScreen(app: NookApp, onAllowCalendar: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs by app.settings.values.collectAsState()
    val weather by app.weather.weather.collectAsState()
    val now by clock()
    var events by remember { mutableStateOf<List<Event>?>(null) }
    var allowed by remember { mutableStateOf(Agenda.allowed(context)) }
    LaunchedEffect(Unit) {
        // Also notices the permission being given, and a calendar that's still catching up.
        while (true) { allowed = Agenda.allowed(context); events = Agenda.on(LocalDateTime.now().toLocalDate(), context); delay(5_000) }
    }
    LaunchedEffect(Unit) { delay(CLOSE_MS); onClose() }

    Column(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches().padding(start = 48.dp, end = 40.dp, top = 32.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PanelTitle(if (now.hour < 12) "Good morning" else "Today", Modifier.weight(1f))
            FilledTonalButton(onClose, Modifier.height(56.dp)) { Text("Close", fontSize = 18.sp) }
        }
        Row(Modifier.fillMaxSize().padding(top = 20.dp, bottom = 40.dp), Arrangement.spacedBy(48.dp)) {
            Column(Modifier.width(520.dp).fillMaxHeight(), Arrangement.SpaceBetween) {
                Column {
                    Text(now.show(if (prefs.clock.twentyFourHour) "H:mm" else "h:mm"), style = clockStyle(200.dp, 700, Palette.Ink), softWrap = false)
                    Text(now.show("EEEE d MMMM"), Modifier.padding(top = 8.dp), fontSize = 28.sp, fontWeight = FontWeight.Medium)
                }
                weather?.let { w ->
                    val night = !w.isDay
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(Brush.verticalGradient(WeatherFace.sky(w.sky, night))).padding(32.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                        SkyIcon(w.sky, night, Modifier.size(104.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${w.temperature}°", style = clockStyle(76.dp, 600, Color.White))
                            Text("Today: ${w.today.sky.label(true).lowercase()}, ${w.today.low}° to ${w.today.high}°", Modifier.padding(top = 6.dp), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                            Text("${w.today.rainChance}% chance of rain", color = Color.White, fontSize = 20.sp)
                        }
                    }
                } ?: Text(if (prefs.city.isEmpty()) "Set your town in settings to see the weather here." else "The weather isn’t available right now.", color = Palette.Quiet, fontSize = 20.sp)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text("Today’s events", fontFamily = DisplayFont, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                val today = events
                when {
                    !allowed -> {
                        Text("Nook can show your events from the calendars on this device. They stay here.", color = Palette.Quiet, fontSize = 20.sp, lineHeight = 28.sp)
                        FilledTonalButton(onAllowCalendar, Modifier.height(56.dp)) { Text("Show my calendar", fontSize = 18.sp) }
                    }
                    today == null -> Text("There’s no calendar on this device. Add your account in Android’s settings to see your events here.", color = Palette.Quiet, fontSize = 20.sp, lineHeight = 28.sp)
                    today.isEmpty() -> Text("Nothing on today.", color = Palette.Quiet, fontSize = 20.sp)
                    else -> today.forEach { Happening(it, now, prefs.clock.twentyFourHour) }
                }
            }
        }
    }
}

@Composable
private fun Happening(event: Event, now: LocalDateTime, twentyFourHour: Boolean) {
    fun time(ms: Long) = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), ZoneId.systemDefault())
    val over = !event.allDay && time(event.end) < now
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.Raised).padding(horizontal = 24.dp, vertical = 16.dp)) {
        Text(event.title, color = if (over) Palette.Quiet else Palette.Ink, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (event.allDay) "All day" else "${time(event.begin).toLocalTime().show(twentyFourHour)} to ${time(event.end).toLocalTime().show(twentyFourHour)}", color = if (over) Palette.Quiet else Palette.Accent, fontSize = 19.sp)
    }
}

/** Long enough to get dressed by, then back to the clock. */
private const val CLOSE_MS = 30 * 60_000L
