package app.nook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import app.nook.ui.faces.show
import java.time.LocalDateTime
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.R
import app.nook.home.*
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Kinds with a screen of their own when opened. */
private val OWN_SCREEN = setOf(Kind.LIGHT, Kind.THERMOSTAT)

private enum class Group(val title: String, val icon: Int, vararg val kinds: Kind) {
    LIGHTS("Lights", R.drawable.ic_bulb, Kind.LIGHT),
    HEATING("Heating", R.drawable.ic_heating, Kind.THERMOSTAT),
    MEDIA("TVs and speakers", R.drawable.ic_tv, Kind.TV, Kind.SPEAKER),
    OTHER("Fans and plugs", R.drawable.ic_plug, Kind.FAN, Kind.PLUG),
    CAMERAS("Cameras", R.drawable.ic_camera, Kind.CAMERA, Kind.DOORBELL),
}

/**
 * The whole home, swiped in from the right. Arranged like Google's own displays: sorts of device down the side, then
 * a card for each that leads with how it is now. Tap a card to switch it, or its arrow for the rest.
 */
@Composable
internal fun HomePage(app: NookApp, now: LocalDateTime, onClose: () -> Unit) {
    val state by app.home.state.collectAsState()
    val prefs by app.settings.values.collectAsState()
    val devices = (state as? HomeLink.State.Ready)?.devices.orEmpty()
    val rooms = remember(devices.map { it.room }) { devices.map { it.room }.filter { it.isNotEmpty() }.distinct().sorted() }
    // Null for the whole home.
    var room by remember(rooms) { mutableStateOf(prefs.room.takeIf { it in rooms }) }
    var group by remember { mutableStateOf<Group?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    val opened = devices.firstOrNull { it.id == open }
    BackHandler(opened != null) { open = null }

    Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 24.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconButton({ if (opened != null) open = null else onClose() }, Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_back), "Back", Modifier.size(30.dp)) }
            // Lights and heating carry their own heading, as on Google's displays.
            if (opened != null && opened.kind in OWN_SCREEN) Spacer(Modifier.weight(1f))
            else if (opened != null || rooms.isEmpty()) PanelTitle(if (opened != null) opened.name else "Smart home", Modifier.weight(1f))
            else Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(8.dp)) {
                (listOf(null) + rooms).forEach { r -> Tab(r ?: "Whole home", r == room) { room = r } }
            }
            // Makes "turn the lights on" mean the ones in here.
            val here = room
            if (opened == null && here != null) TextButton({ app.settings.change { it.copy(room = if (it.room == here) "" else here) } }, Modifier.height(56.dp)) {
                Text(if (prefs.room == here) "Nook is in this room" else "Is Nook in this room?", fontSize = 17.sp)
            }
            Text(now.show(if (prefs.clock.twentyFourHour) "H:mm" else "h:mm"), Modifier.padding(start = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
        when (val s = state) {
            is HomeLink.State.Ready -> when {
                opened != null -> when (opened.kind) {
                    Kind.LIGHT -> LightScreen(opened) { app.home.change(opened, it) }
                    Kind.THERMOSTAT -> ThermostatScreen(opened) { app.home.change(opened, it) }
                    else -> Details(opened) { app.home.change(opened, it) }
                }
                s.devices.isEmpty() -> Connect(app, "There’s nothing in this home that Nook can control.", "Choose another home")
                else -> Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp)) {
                    val here = s.devices.filter { room == null || it.room == room }
                    val groups = Group.entries.filter { g -> here.any { it.kind in g.kinds } }
                    val chosen = group?.takeIf { it in groups }
                    Column(Modifier.width(236.dp).verticalScroll(rememberScrollState()).selectableGroup().padding(bottom = 32.dp), Arrangement.spacedBy(12.dp)) {
                        groups.forEach { g -> GroupTile(g, here.filter { it.kind in g.kinds }, g == chosen) { group = if (g == chosen) null else g } }
                    }
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(here.filter { chosen == null || it.kind in chosen.kinds }
                            // The ones nearby first, then in the order of the tiles.
                            .sortedWith(compareBy({ room == null && it.room != prefs.room }, { it.kind }, { it.room }, { it.name })), key = { it.id }) { device ->
                            Card(device, Modifier.animateItem(), { app.home.change(device, Change.Power(device.on != true)) }) { if (device.watchable) app.cameras.open(device) else open = device.id }
                        }
                    }
                }
            }
            HomeLink.State.Starting -> Note("Connecting to your home.")
            HomeLink.State.SignedOut -> Connect(app, "Connect your Google Home to control your lights, heating and more by voice or from here.", "Connect Google Home")
            is HomeLink.State.Unavailable -> Note(s.why)
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.widthIn(max = 720.dp).padding(start = 16.dp, bottom = 20.dp), color = Palette.Quiet, fontSize = 22.sp, lineHeight = 30.sp)

@Composable
private fun Connect(app: NookApp, text: String, button: String) = Column(Modifier.padding(bottom = 20.dp)) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    Note(problem ?: text)
    Button({ scope.launch { problem = app.home.connect() } }, Modifier.padding(start = 16.dp).height(64.dp)) { Text(button, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Tab(title: String, chosen: Boolean, onChoose: () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(16.dp)).selectable(chosen, role = Role.Tab, onClick = onChoose).height(60.dp).padding(horizontal = 14.dp),
    Arrangement.Center, Alignment.CenterHorizontally,
) {
    Text(title, fontSize = 22.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium, color = if (chosen) Palette.Ink else Palette.Quiet, maxLines = 1)
    Box(Modifier.padding(top = 5.dp).size(26.dp, 4.dp).background(if (chosen) Palette.Accent else Color.Transparent, CircleShape))
}

@Composable
private fun GroupTile(group: Group, devices: List<Device>, chosen: Boolean, onChoose: () -> Unit) {
    val ink = if (chosen) Palette.OnAccent else Palette.Ink
    Column(Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(26.dp)).background(if (chosen) Palette.Accent else Palette.Raised)
        .selectable(chosen, role = Role.RadioButton, onClick = onChoose).padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Icon(painterResource(group.icon), null, Modifier.size(30.dp), tint = ink)
            val on = devices.count { it.online && it.on == true }
            val warmest = devices.mapNotNull { it.current }.maxOrNull()
            Text(if (group == Group.CAMERAS) "${devices.size}" else if (group == Group.HEATING && warmest != null) "${number(warmest)}°" else if (on == 0) "Off" else "$on on", fontSize = 17.sp, color = if (chosen) ink else Palette.Quiet)
        }
        Text(group.title, color = ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun Device.icon() = when (kind) {
    Kind.LIGHT -> R.drawable.ic_bulb
    Kind.PLUG -> R.drawable.ic_plug
    Kind.FAN -> R.drawable.ic_fan
    Kind.THERMOSTAT -> R.drawable.ic_heating
    Kind.TV -> R.drawable.ic_tv
    Kind.SPEAKER -> R.drawable.ic_volume
    Kind.CAMERA -> R.drawable.ic_camera
    Kind.DOORBELL -> R.drawable.ic_bell
}

/** Short, for a card. */
private fun Device.state() = when {
    !online -> "Not responding"
    watchable -> "Watch live"
    on == false -> "Off"
    target != null -> "${number(target)}°" + current?.let { " · ${number(it)}° now" }.orEmpty()
    level != null && kind != Kind.TV -> "On · $level%"
    on == true -> "On"
    else -> "Connected"
}

/** The warm glow of a light, or of heating that's on. Anything else that's on takes the app's own colour. */
@Composable
private fun Device.glow(): Pair<Color, Color> {
    val dark = Palette.Ground.luminance() < 0.5f
    return when (kind) {
        Kind.LIGHT -> if (dark) Color(0xFF4A3C1C) to Color(0xFFFFD27A) else Color(0xFFFFEFC6) to Color(0xFF7A5200)
        Kind.THERMOSTAT -> if (dark) Color(0xFF4B2D20) to Color(0xFFFFB08A) else Color(0xFFFFE1D3) to Color(0xFF9A3B12)
        else -> Palette.Accent.copy(alpha = 0.22f).compositeOver(Palette.Ground) to Palette.Accent
    }
}

@Composable
private fun Card(device: Device, modifier: Modifier, onToggle: () -> Unit, onOpen: () -> Unit) {
    val on = device.on == true && device.online
    val (fill, tint) = if (on) device.glow() else Palette.Raised to Palette.Quiet
    val shade by animateColorAsState(fill, tween(220), label = "card")
    // A tap shouldn't switch the heating off by accident, so that opens its controls.
    val switches = device.on != null && device.kind != Kind.THERMOSTAT
    Column(
        modifier.height(186.dp).clip(RoundedCornerShape(30.dp)).drawBehind { drawRect(shade) }.alpha(if (device.online) 1f else 0.5f)
            .then(if (!device.online) Modifier else if (switches) Modifier.toggleable(on, role = Role.Switch, onValueChange = { onToggle() }) else Modifier.clickable(onClickLabel = if (device.watchable) "Watch live" else "More controls", onClick = onOpen))
            .padding(start = 22.dp, bottom = 18.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Icon(painterResource(device.icon()), null, Modifier.padding(top = 8.dp).size(34.dp), tint = tint)
            if (device.online && device.hasMore) IconButton(onOpen, Modifier.size(64.dp)) {
                Icon(painterResource(R.drawable.ic_back), "More controls for ${device.name}", Modifier.size(26.dp).graphicsLayer { rotationZ = 180f }, tint = tint)
            }
        }
        Spacer(Modifier.weight(1f))
        Text(device.state(), color = if (on) tint else Palette.Ink, fontFamily = DisplayFont, fontSize = if (device.online) 28.sp else 22.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(device.name, Modifier.padding(end = 18.dp), fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(device.room, Modifier.padding(end = 18.dp), color = Palette.Quiet, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Details(device: Device, onChange: (Change) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(28.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(painterResource(device.icon()), null, Modifier.size(40.dp), tint = if (device.on == true) device.glow().second else Palette.Quiet)
        Column(Modifier.weight(1f)) {
            Text(device.state(), fontFamily = DisplayFont, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
            if (device.room.isNotEmpty()) Text(device.room, color = Palette.Quiet, fontSize = 20.sp)
        }
        if (device.on != null) Choices(listOf(true, false), device.on, { if (it) "On" else "Off" }, height = 68.dp) { onChange(Change.Power(it)) }
    }
    if (device.target != null) Row(Modifier.align(Alignment.CenterHorizontally), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
        // Works from what's shown, so quick taps add up.
        fun nudge(by: Double) = onChange(Change.Target((device.target + by).coerceIn(TARGETS.start, TARGETS.endInclusive)))
        FilledTonalButton({ nudge(-0.5) }, Modifier.size(88.dp).semantics { contentDescription = "Cooler" }, contentPadding = PaddingValues(0.dp)) { Text("−", fontSize = 40.sp) }
        Text("${number(device.target)}°", Modifier.widthIn(min = 200.dp), style = clockStyle(96.dp, 700, Palette.Ink), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        FilledTonalButton({ nudge(0.5) }, Modifier.size(88.dp).semantics { contentDescription = "Warmer" }, contentPadding = PaddingValues(0.dp)) { Text("+", fontSize = 40.sp) }
    }
    if (device.level != null) {
        // Sent on letting go: a device can't keep up with every step of a drag.
        var dragging by remember(device.id) { mutableStateOf<Float?>(null) }
        BarSlider(if (device.kind == Kind.LIGHT) "Brightness" else if (device.kind == Kind.FAN) "Speed" else "Volume",
            if (device.kind == Kind.LIGHT) R.drawable.ic_brightness else if (device.kind == Kind.FAN) R.drawable.ic_fan else R.drawable.ic_volume,
            dragging ?: (device.level / 100f), onDone = { dragging?.let { onChange(Change.Level((it * 100).roundToInt())) }; dragging = null }) { dragging = it }
    }
    if (device.whites || device.colours) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
        Shade.entries.filter { device.settle(Change.Paint(it)) != null }.forEach { shade ->
            val chosen = device.shade == shade
            Box(Modifier.size(68.dp).clip(CircleShape).background(if (chosen) Palette.Ink else Color.Transparent)
                .selectable(chosen, role = Role.RadioButton) { onChange(Change.Paint(shade)) }.semantics { contentDescription = shade.title }, Alignment.Center) {
                Box(Modifier.size(58.dp).background(Palette.Ground, CircleShape).padding(3.dp).background(shade.swatch(), CircleShape))
            }
        }
    }
}

internal fun Shade.swatch() = hue?.let { Color.hsv(it.toFloat(), saturation / 100f * 0.8f, 0.95f) } ?: when (this) {
    Shade.WARM -> Color(0xFFFFD6A0)
    Shade.DAYLIGHT -> Color(0xFFDCE9FF)
    else -> Color(0xFFFFF3E0)
}
