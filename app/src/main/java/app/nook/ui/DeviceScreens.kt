package app.nook.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.R
import app.nook.home.Change
import app.nook.home.Device
import app.nook.home.Shade
import app.nook.home.TARGETS
import app.nook.home.number
import app.nook.home.settle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// The dial is three quarters of a circle, open at the bottom, like Google's displays.
private const val START = 135f
private const val SWEEP = 270f

/** Where a touch at [at] falls on a dial of [size], from 0 at the bottom left to 1 at the bottom right. */
private fun fractionAt(at: Offset, size: androidx.compose.ui.unit.IntSize): Float {
    val angle = Math.toDegrees(atan2((at.y - size.height / 2f).toDouble(), (at.x - size.width / 2f).toDouble())).toFloat()
    val along = ((angle - START) % 360f + 360f) % 360f
    // In the gap at the bottom: whichever end is nearer.
    if (along > SWEEP) return if (along > SWEEP + (360f - SWEEP) / 2f) 0f else 1f
    return along / SWEEP
}

/** Whether a touch at [at] is on the ring, not in the middle, where the numbers and buttons are. */
private fun onRing(at: Offset, size: androidx.compose.ui.unit.IntSize): Boolean {
    val outer = min(size.width, size.height) / 2f
    return kotlin.math.hypot(at.x - size.width / 2f, at.y - size.height / 2f) in outer * 0.66f..outer * 1.05f
}

/**
 * A three-quarter ring to drag round. [value] and what [onDrag] gives are 0 to 1. [onDone] comes on letting go, since a
 * light or a thermostat can't keep up with every step of a drag.
 */
@Composable
private fun Dial(
    value: Float, ink: Color, track: Color, size: Dp, description: String, state: String,
    onDrag: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, fill: Color = Color.Transparent,
    marker: Float? = null, content: @Composable BoxScope.() -> Unit,
) {
    val shown by animateFloatAsState(value, tween(120, easing = Settle), label = "dial")
    val ground = Palette.Ground
    Box(
        modifier.size(size)
            .semantics {
                contentDescription = description
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                setProgress { onDrag(it.coerceIn(0f, 1f)); onDone(); true }
            }
            .pointerInput(Unit) {
                var held = false
                detectDragGestures(onDragStart = { held = onRing(it, this.size) }, onDragEnd = { if (held) onDone() }, onDragCancel = { if (held) onDone() }) { change, _ ->
                    if (held) onDrag(fractionAt(change.position, this.size))
                }
            }
            .pointerInput(Unit) { detectTapGestures { if (onRing(it, this.size)) { onDrag(fractionAt(it, this.size)); onDone() } } },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val knob = 28.dp.toPx()
            val inset = knob / 2 + 4.dp.toPx()
            val arc = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            if (fill != Color.Transparent) drawCircle(fill, radius = this.size.minDimension / 2f)
            drawArc(track, START, SWEEP, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(ink, START, SWEEP * shown, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            val radius = arc.width / 2f
            fun point(f: Float): Offset {
                val a = Math.toRadians((START + SWEEP * f).toDouble())
                return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
            }
            marker?.let { drawCircle(ink.copy(alpha = 0.55f), radius = 8.dp.toPx(), center = point(it)) }
            val p = point(shown)
            drawCircle(ink, radius = knob / 2f, center = p)
            drawCircle(if (fill != Color.Transparent) fill else ground, radius = knob / 2f - 4.dp.toPx(), center = p)
        }
        content()
    }
}

/** Sizes a dial to the room there is. */
@Composable
private fun DialSpace(modifier: Modifier, content: @Composable (Dp) -> Unit) = BoxWithConstraints(modifier, Alignment.Center) {
    content(min(maxWidth.value, maxHeight.value).dp - 8.dp)
}

@Composable
private fun lightInk(): Pair<Color, Color> =
    if (Palette.Ground.luminance() < 0.5f) Color(0xFFFFB45C) to Color(0xFF4A3C1C) else Color(0xFFD86F00) to Color(0xFFF5DCC0)

@Composable
private fun heatInk(): Triple<Color, Color, Color> =
    // Ink, the ring behind it, and the glow of the disc.
    if (Palette.Ground.luminance() < 0.5f) Triple(Color(0xFFFFB08A), Color(0xFF7A4530), Color(0xFF3A241B))
    else Triple(Color(0xFF8A2E0C), Color(0xFFF0B49A), Color(0xFFFBDCCD))

/** The heading on the left, as on Google's displays: the room in small capitals, then the name. */
@Composable
private fun Heading(device: Device) = Column {
    if (device.room.isNotEmpty()) Text(device.room, color = Palette.Quiet, fontSize = 20.sp)
    Text(device.name, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MenuItem(icon: Int, title: String, chosen: Boolean, onChoose: () -> Unit) {
    val ink = if (chosen) Palette.Accent else Palette.Quiet
    Row(
        Modifier.clip(RoundedCornerShape(20.dp)).selectable(chosen, role = Role.Tab, onClick = onChoose).heightIn(min = 64.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(32.dp), tint = ink)
        Text(title, color = if (chosen) Palette.Accent else Palette.Ink, fontSize = 24.sp, fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal)
    }
}

// --- Lights ---

/** A light: brightness on a big dial, and colours if it has them. */
@Composable
internal fun LightScreen(device: Device, onChange: (Change) -> Unit) {
    var colours by remember(device.id) { mutableStateOf(false) }
    val canPaint = device.whites || device.colours
    Row(Modifier.fillMaxSize().padding(start = 16.dp, bottom = 24.dp)) {
        Column(Modifier.width(320.dp).fillMaxHeight().selectableGroup(), Arrangement.spacedBy(8.dp)) {
            Heading(device)
            Spacer(Modifier.height(24.dp))
            if (device.level != null) MenuItem(R.drawable.ic_brightness, "Brightness", !colours || !canPaint) { colours = false }
            if (canPaint) MenuItem(R.drawable.ic_palette, if (device.colours) "Colour" else "White", colours || device.level == null) { colours = true }
        }
        if (canPaint && (colours || device.level == null)) Colours(device, Modifier.weight(1f), onChange)
        else Brightness(device, Modifier.weight(1f), onChange)
    }
}

@Composable
private fun Brightness(device: Device, modifier: Modifier, onChange: (Change) -> Unit) = Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
    val on = device.on == true
    var dragging by remember(device.id) { mutableStateOf<Float?>(null) }
    val level = dragging ?: if (on) (device.level ?: 100) / 100f else 0f
    val percent = (level * 100).roundToInt()
    val (ink, track) = lightInk()
    val shownInk by animateColorAsState(if (on || dragging != null) ink else Palette.Line, tween(200, easing = Settle), label = "light")
    DialSpace(Modifier.weight(1f).fillMaxWidth()) { size ->
        Dial(level, shownInk, track, size, "Brightness of ${device.name}", if (on || dragging != null) "$percent%" else "Off",
            onDrag = { dragging = it.coerceAtLeast(0.01f) },
            onDone = {
                dragging?.let { val p = (it * 100).roundToInt().coerceIn(1, 100); onChange(Change.Level(p)) }
                dragging = null
            }) {
            if (on || dragging != null) Row(verticalAlignment = Alignment.Top) {
                Text("$percent", style = clockStyle(size * 0.3f, 400, shownInk))
                Text("%", Modifier.padding(top = size * 0.04f), color = shownInk, fontSize = 30.sp)
            } else Text("Off", style = clockStyle(size * 0.2f, 400, Palette.Quiet))
        }
    }
    OutlinedButton({ onChange(Change.Power(!on)) }, Modifier.padding(top = 4.dp).height(60.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Palette.Line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Accent)) {
        Text(if (on) "Turn off" else "Turn on", fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
private fun Colours(device: Device, modifier: Modifier, onChange: (Change) -> Unit) {
    val shades = Shade.entries.filter { device.settle(Change.Paint(it)) != null }
    LazyVerticalGrid(GridCells.Adaptive(132.dp), modifier.fillMaxHeight().padding(start = 24.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
        items(shades, key = { it.name }) { shade ->
            val chosen = device.shade == shade
            Column(Modifier.clip(RoundedCornerShape(20.dp)).selectable(chosen, role = Role.RadioButton) { onChange(Change.Paint(shade)) }.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(96.dp).border(4.dp, if (chosen) Palette.Ink else Color.Transparent, CircleShape).padding(8.dp).background(shade.swatch(), CircleShape))
                Text(shade.title, Modifier.padding(top = 8.dp), fontSize = 18.sp, fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

// --- Heating ---

/** A thermostat: the target on a big round dial, with the room's temperature marked on it, and the mode beside it. */
@Composable
internal fun ThermostatScreen(device: Device, onChange: (Change) -> Unit) {
    val heating = device.on != false
    val span = (TARGETS.endInclusive - TARGETS.start).toFloat()
    fun fraction(c: Double) = ((c - TARGETS.start) / span).toFloat().coerceIn(0f, 1f)
    fun celsius(f: Float) = (TARGETS.start + f * span * 1.0).let { (it * 2).roundToInt() / 2.0 }
    var dragging by remember(device.id) { mutableStateOf<Double?>(null) }
    val target = dragging ?: device.target ?: TARGETS.start
    val (ink, ring, glow) = heatInk()
    val shownInk by animateColorAsState(if (heating) ink else Palette.Quiet, tween(200, easing = Settle), label = "heat")
    val shownGlow by animateColorAsState(if (heating) glow else Palette.Raised, tween(200, easing = Settle), label = "glow")
    fun set(c: Double) = onChange(Change.Target(c.coerceIn(TARGETS.start, TARGETS.endInclusive)))

    Row(Modifier.fillMaxSize().padding(start = 16.dp, bottom = 24.dp), Arrangement.spacedBy(32.dp)) {
        DialSpace(Modifier.weight(1.1f).fillMaxHeight()) { size ->
            Dial(fraction(target), shownInk, if (heating) ring else Palette.Line, size, "Temperature for ${device.name}",
                if (heating) "Heating to ${number(target)} degrees" else "Off",
                onDrag = { dragging = celsius(it) }, onDone = { dragging?.let(::set); dragging = null },
                fill = shownGlow, marker = device.current?.let(::fraction)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (heating) {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(number(target), style = clockStyle(size * 0.28f, 400, shownInk))
                            Text("°", color = shownInk, fontSize = 40.sp)
                        }
                        Text("Heating", color = shownInk, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                    } else Text("Off", style = clockStyle(size * 0.22f, 400, Palette.Quiet))
                    if (heating) Row(Modifier.padding(top = size * 0.03f), Arrangement.spacedBy(size * 0.08f)) {
                        // Works from what's shown, so quick taps add up.
                        Nudge("−", "Cooler", shownInk) { set(target - 0.5) }
                        Nudge("+", "Warmer", shownInk) { set(target + 0.5) }
                    }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(16.dp)) {
            Heading(device)
            Spacer(Modifier.height(8.dp))
            Tile(R.drawable.ic_heating, "Mode", if (heating) "Heat" else "Off", heating, glow, ink) { onChange(Change.Power(!heating)) }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.Raised).padding(horizontal = 24.dp, vertical = 8.dp)) {
                device.current?.let { Line("Indoor temperature", "${number(it)}°") }
                Line("Set to", if (heating) "${number(target)}°" else "Off")
            }
        }
    }
}

@Composable
private fun Nudge(symbol: String, description: String, ink: Color, onClick: () -> Unit) =
    Box(Modifier.size(88.dp).clip(CircleShape).clickable(onClickLabel = description, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, Alignment.Center) {
        Text(symbol, color = ink, fontSize = 44.sp, fontWeight = FontWeight.Light)
    }

@Composable
private fun Tile(icon: Int, title: String, value: String, chosen: Boolean, glow: Color, ink: Color, onClick: () -> Unit) {
    val fill by animateColorAsState(if (chosen) glow else Palette.Raised, tween(200, easing = Settle), label = "tile")
    val tint = if (chosen) ink else Palette.Ink
    Row(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(48.dp)).background(fill)
        .clickable(onClickLabel = if (chosen) "Turn off" else "Turn on", role = Role.Switch, onClick = onClick).padding(horizontal = 28.dp),
        Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(32.dp), tint = tint)
        Column {
            Text(title, color = tint, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            Text(value, color = tint, fontSize = 20.sp)
        }
    }
}

@Composable
private fun Line(label: String, value: String) = Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Text(label, fontSize = 20.sp)
    Text(value, fontSize = 20.sp, fontWeight = FontWeight.Medium)
}
