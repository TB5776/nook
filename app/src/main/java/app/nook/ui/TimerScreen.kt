package app.nook.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.data.Item
import kotlinx.coroutines.delay

/** Which timer to show: one that's going off, the one asked for, or failing that the next to finish. */
internal fun focusOf(timers: List<Item>, wanted: Long?): Item? =
    timers.firstOrNull { it.ringing } ?: timers.firstOrNull { it.id == wanted } ?: timers.firstOrNull { !it.paused } ?: timers.firstOrNull()

/**
 * One timer, big enough to read and stop from across the kitchen. The line around it runs out as the time does.
 * [onClose] is null where there's nothing to go back to but stopping it.
 */
@Composable
fun TimerScreen(items: List<Item>, wanted: Long?, onFocus: (Long) -> Unit, onPause: (Long, Boolean) -> Unit, onDismiss: (Long) -> Unit, onClose: (() -> Unit)?) {
    val timers = items.filter { it.kind == Item.Kind.TIMER }
    // Keeps the last one up while the screen slides away.
    var last by remember { mutableStateOf<Item?>(null) }
    val item = focusOf(timers, wanted)?.also { last = it } ?: last ?: return
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1_000 - value % 1_000) } }
    val ringing = timers.filter { it.ringing }

    Box(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches().padding(horizontal = 40.dp, vertical = 28.dp)) {
        if (onClose != null && ringing.isEmpty()) FilledTonalButton(onClose, Modifier.align(Alignment.TopEnd).height(56.dp)) { Text("Close", fontSize = 18.sp) }
        Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(44.dp), Alignment.CenterHorizontally) {
            Text(
                when {
                    ringing.size > 1 -> "${ringing.size} timers are done"
                    item.ringing -> if (item.label.isEmpty()) "Time’s up" else "${item.title()} timer is done"
                    else -> item.title()
                },
                Modifier.widthIn(max = 900.dp), fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 48.sp, lineHeight = 56.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Ring(item, now)
            if (item.ringing) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Button({ ringing.forEach { onDismiss(it.id) } }, Modifier.size(440.dp, 88.dp)) { Text("Stop", fontSize = 28.sp, fontWeight = FontWeight.Medium) }
                Text("Or say “Hey Nook, stop”", color = Palette.Quiet, fontSize = 20.sp)
            } else Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                FilledTonalButton({ onDismiss(item.id) }, Modifier.size(212.dp, 88.dp)) { Text("Cancel", fontSize = 26.sp, fontWeight = FontWeight.Medium) }
                Button({ onPause(item.id, !item.paused) }, Modifier.size(212.dp, 88.dp)) { Text(if (item.paused) "Resume" else "Pause", fontSize = 26.sp, fontWeight = FontWeight.Medium) }
            }
        }
        val others = timers.filter { it.id != item.id }
        if (others.isNotEmpty() && ringing.isEmpty()) Row(Modifier.align(Alignment.BottomCenter), Arrangement.spacedBy(12.dp)) {
            others.take(4).forEach { other ->
                Box(Modifier.height(56.dp).clip(CircleShape).background(Palette.Raised).clickable(onClickLabel = "Show this timer") { onFocus(other.id) }.padding(horizontal = 24.dp), Alignment.Center) { Compact(other, now) }
            }
        }
    }
}

@Composable
private fun Ring(item: Item, now: Long) {
    val fraction = if (item.ringing || item.length <= 0) 0f else (item.left(now).toFloat() / item.length).coerceIn(0f, 1f)
    val left by animateFloatAsState(fraction, tween(400, easing = Settle), label = "left")
    val line = Palette.Line
    val accent = if (item.paused) Palette.Quiet else Palette.Accent
    val pulse = if (item.ringing) rememberInfiniteTransition(label = "pulse").animateFloat(1f, 0.55f, infiniteRepeatable(tween(700, easing = Settle), RepeatMode.Reverse), label = "pulse") else null
    Box(
        Modifier.height(232.dp).widthIn(min = 520.dp)
            .then(if (pulse != null) Modifier.graphicsLayer { alpha = pulse.value }.background(Palette.Accent, CircleShape) else Modifier.drawBehind {
                val width = 12.dp.toPx()
                val shape = capsule(Size(size.width - width, size.height - width), width / 2)
                drawPath(shape, line, style = Stroke(width))
                if (left > 0f) {
                    val measure = PathMeasure().apply { setPath(shape, false) }
                    // The gap grows clockwise from the top, like a clock hand sweeping the time away.
                    val rest = Path().also { measure.getSegment(measure.length * (1 - left), measure.length, it) }
                    drawPath(rest, accent, style = Stroke(width, cap = StrokeCap.Round))
                }
            })
            .padding(horizontal = 72.dp),
        Alignment.Center,
    ) {
        Text(if (item.ringing) "0:00" else countdown(item.left(now)), style = clockStyle(136.dp, 700, if (item.ringing) Palette.OnAccent else if (item.paused) Palette.Quiet else Palette.Ink), maxLines = 1)
    }
}

/** A pill shape that starts at the middle of the top and goes round clockwise. */
private fun capsule(size: Size, inset: Float) = Path().apply {
    val r = size.height / 2
    val right = inset + size.width
    val bottom = inset + size.height
    moveTo(inset + size.width / 2, inset)
    lineTo(right - r, inset)
    arcTo(Rect(right - 2 * r, inset, right, bottom), -90f, 180f, false)
    lineTo(inset + r, bottom)
    arcTo(Rect(inset, inset, inset + 2 * r, bottom), 90f, 180f, false)
    close()
}
