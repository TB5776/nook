package app.nook.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.Conversation
import app.nook.Phase
import kotlin.math.PI
import kotlin.math.sin

private val FADE = 260.dp
/** Kept clear on the right for the robot, which grows there while Nook listens. */
private val ROBOT_ROOM = 360.dp

/** One line of the conversation on screen: something said to Nook, or its answer. */
private data class Said(val id: Int, val text: String, val waiting: Boolean = false, val long: Boolean = false)

/**
 * Rises from the bottom while Nook is listening, thinking or replying. Tap to put it away. What's being said is
 * big; once Nook answers, it shrinks into the small line above and the answer comes in beneath it.
 */
@Composable
fun AssistantSheet(conversation: Conversation, onDismiss: () -> Unit, modifier: Modifier) {
    val active = conversation.phase != Phase.IDLE
    // Keep the last words up while it slides away.
    var last by remember { mutableStateOf(conversation) }
    if (active) last = conversation
    // Each question and answer keeps the same id while it's up, so it can change size rather than be replaced.
    var turn by remember { mutableIntStateOf(0) }
    var was by remember { mutableStateOf(Phase.IDLE) }
    if (last.phase != was) {
        if (last.phase == Phase.LISTENING && (was == Phase.REPLYING || was == Phase.IDLE)) turn++
        was = last.phase
    }
    val lines = if (last.phase == Phase.REPLYING) listOfNotNull(
        Said(2 * turn, last.heard).takeIf { last.heard.isNotEmpty() },
        Said(2 * turn + 1, last.reply, long = last.reply.length > 180),
    ) else listOfNotNull(
        Said(2 * turn - 1, last.reply).takeIf { last.reply.isNotEmpty() },
        Said(2 * turn, last.heard.ifEmpty { "Listening" }, waiting = last.heard.isEmpty()),
    )
    AnimatedVisibility(active, modifier,
        enter = fadeIn(tween(240, easing = Settle)) + slideInVertically(tween(240, easing = Settle)) { it / 8 },
        exit = fadeOut(tween(160, easing = Settle))) {
        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Dismiss", onClick = onDismiss),
            contentAlignment = Alignment.BottomStart,
        ) {
            val ground = Palette.Ground
            Column(
                // Fades in above the words and is solid behind them, however many there are, so the clock never shows through.
                Modifier.fillMaxWidth().drawBehind {
                    val solid = FADE.toPx()
                    drawRect(Brush.verticalGradient(
                        0f to ground.copy(alpha = 0f), 0.25f to ground.copy(alpha = 0.16f), 0.5f to ground.copy(alpha = 0.5f),
                        0.75f to ground.copy(alpha = 0.84f), 1f to ground, startY = 0f, endY = solid))
                }.heightIn(min = FADE + 292.dp).padding(start = 56.dp, end = ROBOT_ROOM, top = FADE, bottom = 48.dp),
                verticalArrangement = Arrangement.Bottom,
            ) { Lines(lines) }
        }
    }
}

/** The lines, oldest first. The newest is big; a line that's gone fades away and one that's new rises in. */
@Composable
private fun ColumnScope.Lines(lines: List<Said>) {
    val shown = remember { mutableStateListOf<Pair<Said, MutableTransitionState<Boolean>>>() }
    // Brings the list on screen up to date, keeping lines that are leaving until they've faded.
    val wanted = lines.associateBy { it.id }
    shown.forEachIndexed { i, (line, state) ->
        val now = wanted[line.id]
        if (now == null) state.targetState = false else if (now != line) shown[i] = now to state
    }
    lines.filter { l -> shown.none { it.first.id == l.id } }.forEach { l ->
        shown += l to MutableTransitionState(shown.isEmpty()).apply { targetState = true }
    }
    shown.removeAll { (_, state) -> !state.targetState && state.isIdle && !state.currentState }
    val newest = lines.lastOrNull()?.id
    for ((line, state) in shown) key(line.id) {
        AnimatedVisibility(state,
            enter = fadeIn(tween(320, 120, Settle)) + expandVertically(tween(SHRINK_MS, easing = Settle), expandFrom = Alignment.Top),
            exit = fadeOut(tween(160, easing = Settle)) + shrinkVertically(tween(320, easing = Settle), shrinkTowards = Alignment.Top)) {
            Line(line, big = line.id == newest)
        }
    }
}

@Composable
private fun Line(line: Said, big: Boolean) {
    val bigSize = if (line.long) 28f else 38f
    val spec = tween<Float>(SHRINK_MS, easing = Settle)
    val size by animateFloatAsState(if (big) bigSize else 22f, spec, label = "size")
    val height by animateFloatAsState(if (big) bigSize + 10f else 30f, spec, label = "height")
    val gap by animateDpAsState(if (big) 0.dp else 20.dp, tween(SHRINK_MS, easing = Settle), label = "gap")
    val colour by animateColorAsState(if (big && !line.waiting) Palette.Ink else Palette.Quiet, tween(SHRINK_MS, easing = Settle), label = "colour")
    Text(line.text, Modifier.padding(bottom = gap), color = colour, fontFamily = DisplayFont, fontWeight = FontWeight.Medium,
        fontSize = size.sp, lineHeight = height.sp)
}

/** How long a line takes to shrink out of the way of the answer. */
private const val SHRINK_MS = 520

/** Five bars: lively while listening, slow while thinking. */
@Composable
fun Ripple(fast: Boolean) {
    val t by rememberInfiniteTransition(label = "ripple")
        .animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(if (fast) 900 else 2_200, easing = LinearEasing)), label = "t")
    val color = Palette.Accent
    Box(Modifier.size(76.dp, 36.dp).drawBehind {
        val w = size.width / 9
        repeat(5) { i ->
            val h = size.height * (0.3f + 0.7f * (0.5f + 0.5f * sin(t - i * 0.9f)))
            drawRoundRect(color, Offset(i * 2 * w, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
        }
    })
}
