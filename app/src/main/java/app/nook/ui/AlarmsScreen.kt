package app.nook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.R
import app.nook.brain.Phrases
import app.nook.data.Alarm
import app.nook.ui.faces.shortTime
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

/** Every alarm, and the page for changing one. */
@Composable
fun AlarmsScreen(app: NookApp, now: LocalDateTime, onClose: () -> Unit) {
    val alarms by app.alarms.all.collectAsState()
    val prefs by app.settings.values.collectAsState()
    var editing by remember { mutableStateOf<Alarm?>(null) }
    BackHandler(editing != null) { editing = null }
    Column(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches().imePadding().padding(start = 32.dp, end = 40.dp, top = 24.dp)) {
        val open = editing
        if (open != null) return@Column Editor(open, prefs.clock.twentyFourHour, prefs.sunriseMinutes, { editing = null }, { app.alarms.delete(listOf(open.id)); editing = null }) {
            app.alarms.save(it)
            editing = null
        }
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconButton(onClose, Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_back), "Back", Modifier.size(30.dp)) }
            PanelTitle("Alarms", Modifier.weight(1f))
            Button({ editing = Alarm(time = LocalTime.of(7, 0)) }, Modifier.height(56.dp)) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(24.dp))
                Text("New alarm", Modifier.padding(start = 8.dp), fontSize = 18.sp)
            }
        }
        val next = remember(alarms, now) { alarms.filter { it.on && !it.ringing }.mapNotNull { it.next() }.minOrNull() }
        Text(
            if (next != null) ((next - System.currentTimeMillis()) / 60_000 + 1).let { minutes ->
                if (minutes < 48 * 60) "The next one goes off in ${Phrases.length(Duration.ofMinutes(minutes))}." else "The next one goes off in ${minutes / (24 * 60)} days."
            }
            else if (alarms.isEmpty()) "No alarms yet. You can also say “Hey Nook, wake me up at seven on weekdays”." else "They’re all switched off.",
            Modifier.padding(start = 64.dp, bottom = 16.dp), color = Palette.Quiet, fontSize = 20.sp,
        )
        LazyColumn(Modifier.fillMaxSize().padding(start = 48.dp), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(alarms, key = { it.id }) { alarm ->
                Row(
                    Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Palette.Raised).clickable(onClickLabel = "Change this alarm") { editing = alarm }.padding(horizontal = 28.dp, vertical = 18.dp),
                    Arrangement.spacedBy(28.dp), Alignment.CenterVertically,
                ) {
                    val ink = if (alarm.on) Palette.Ink else Palette.Quiet
                    Text(alarm.time.show(prefs.clock.twentyFourHour), Modifier.widthIn(min = 220.dp), style = clockStyle(52.dp, 600, ink), maxLines = 1)
                    Column(Modifier.weight(1f)) {
                        if (alarm.label.isNotEmpty()) Text(alarm.label.replaceFirstChar(Char::uppercase), color = ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(alarm.snoozedUntil?.let { "Snoozed until ${shortTime(it, prefs.clock.twentyFourHour).substringAfter(' ')}" } ?: alarm.about(now), color = if (alarm.snoozedUntil != null) Palette.Accent else Palette.Quiet, fontSize = 19.sp, maxLines = 1)
                    }
                    if (alarm.snoozedUntil != null) TextButton({ app.alarms.finish(listOf(alarm.id), System.currentTimeMillis()) }, Modifier.height(56.dp)) { Text("Stop", fontSize = 18.sp) }
                    Switch(alarm.on, { app.alarms.switch(listOf(alarm.id), it, System.currentTimeMillis()) }, Modifier.semantics { contentDescription = "Alarm at ${alarm.time.show(prefs.clock.twentyFourHour)}" })
                }
            }
        }
    }
}

private fun Alarm.about(now: LocalDateTime): String {
    if (days.isNotEmpty()) return Phrases.days(days).replaceFirstChar(Char::uppercase)
    val at = next()?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), java.time.ZoneId.systemDefault()).toLocalDate() } ?: return "Once"
    return when (at) { now.toLocalDate() -> "Once, today"; now.toLocalDate().plusDays(1) -> "Once, tomorrow"; else -> "Once, on ${Phrases.date(at.atStartOfDay())}" }
}

@Composable
private fun Editor(alarm: Alarm, twentyFourHour: Boolean, sunriseMinutes: Int, onCancel: () -> Unit, onDelete: () -> Unit, onSave: (Alarm) -> Unit) {
    var hour by remember { mutableIntStateOf(alarm.time.hour) }
    var minute by remember { mutableIntStateOf(alarm.time.minute) }
    var days by remember { mutableStateOf(alarm.days) }
    var label by remember { mutableStateOf(alarm.label) }
    var sunrise by remember { mutableStateOf(alarm.sunrise) }
    fun save() {
        val time = LocalTime.of(hour, minute)
        val now = System.currentTimeMillis()
        // Changing just the name of one set for next week shouldn't bring it forward to tomorrow.
        val same = alarm.on && alarm.id != 0L && time == alarm.time && days == alarm.days
        onSave(alarm.copy(time = time, days = days, label = label.trim(), sunrise = sunrise, on = true, after = if (same) alarm.after else now,
            ringingSince = if (same) alarm.ringingSince else null, snoozedUntil = if (same) alarm.snoozedUntil else null))
    }
    Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        IconButton(onCancel, Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_back), "Back without saving", Modifier.size(30.dp)) }
        PanelTitle(if (alarm.id == 0L) "New alarm" else "Change alarm", Modifier.weight(1f))
        if (alarm.id != 0L) TextButton(onDelete, Modifier.height(56.dp)) { Text("Delete", fontSize = 18.sp) }
        Button(::save, Modifier.height(56.dp)) { Text("Save", fontSize = 18.sp) }
    }
    Row(Modifier.fillMaxSize().padding(start = 48.dp, top = 24.dp), Arrangement.spacedBy(64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.size(340.dp, ROW.dp).clip(RoundedCornerShape(28.dp)).background(Palette.Raised))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (twentyFourHour) Wheel("Hour", 24, hour, { "%02d".format(it) }) { hour = it }
                    else Wheel("Hour", 12, hour % 12, { "${(it + 11) % 12 + 1}" }) { hour = it + if (hour >= 12) 12 else 0 }
                    Text(":", style = clockStyle(64.dp, 600, Palette.Ink))
                    Wheel("Minute", 60, minute, { "%02d".format(it) }) { minute = it }
                }
            }
            if (!twentyFourHour) Choices(listOf(false, true), hour >= 12, { if (it) "PM" else "AM" }, 64.dp) { pm -> hour = hour % 12 + if (pm) 12 else 0 }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 32.dp), Arrangement.spacedBy(28.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Repeat", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DayOfWeek.entries.forEach { day ->
                        val on = day in days
                        val fill by animateColorAsState(if (on) Palette.Accent else Palette.Raised, label = "day")
                        Box(Modifier.size(64.dp).clip(CircleShape).background(fill).toggleable(on, role = Role.Checkbox) { days = if (it) days + day else days - day }
                            .semantics { contentDescription = day.getDisplayName(TextStyle.FULL, Locale.UK) }, Alignment.Center) {
                            Text(day.getDisplayName(TextStyle.SHORT, Locale.UK).take(2), Modifier.clearAndSetSemantics { }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (on) Palette.OnAccent else Palette.Ink)
                        }
                    }
                }
                Text(if (days.isEmpty()) "Goes off once." else "Goes off ${Phrases.days(days)}.", color = Palette.Quiet, fontSize = 18.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Name", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(label, { label = it.take(40) }, Modifier.fillMaxWidth().semantics { contentDescription = "Name" }, singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
            }
            Column {
                Toggle("Sunrise", sunrise && sunriseMinutes > 0) { sunrise = it }
                Text(when {
                    sunriseMinutes == 0 -> "Sunrises are switched off in settings, under Alarms and night."
                    hour !in 4..10 -> "Only for alarms between 4am and 11am."
                    else -> "The screen slowly brightens for $sunriseMinutes minutes beforehand."
                }, color = Palette.Quiet, fontSize = 18.sp)
            }
        }
    }
}

private const val ROW = 88

/** Numbers that spin under the finger and go round for ever. Tap one above or below to move to it. */
@Composable
private fun Wheel(name: String, count: Int, value: Int, label: (Int) -> String, onChange: (Int) -> Unit) {
    val list = rememberLazyListState(count * 500 + value)
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onChange)
    val row = with(LocalDensity.current) { ROW.dp.toPx() }
    /** Which row is in the middle, counting the part of one that's scrolled past. */
    fun place() = list.firstVisibleItemIndex + list.firstVisibleItemScrollOffset / row
    val middle by remember { derivedStateOf { place().roundToInt() % count } }
    LaunchedEffect(list) { snapshotFlow { middle }.collect { change(it) } }
    LazyColumn(
        Modifier.size(150.dp, (ROW * 3).dp).semantics { contentDescription = name; stateDescription = label(middle) }, list,
        contentPadding = PaddingValues(vertical = ROW.dp), flingBehavior = rememberSnapFlingBehavior(list),
    ) {
        items(count * 1_000) { at ->
            Box(Modifier.fillMaxWidth().height(ROW.dp).clickable(null, null) { scope.launch { list.animateScrollToItem(at) } }
                .graphicsLayer {
                    val away = (place() - at).absoluteValue.coerceAtMost(1.5f)
                    alpha = 1f - away * 0.6f
                    scaleX = 1f - away * 0.25f
                    scaleY = scaleX
                }, Alignment.Center) { Text(label(at % count), style = clockStyle(64.dp, 600, Palette.Ink), maxLines = 1) }
        }
    }
}
