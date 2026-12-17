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

/** Rises from the bottom while Nook is listening, thinking or replying. Tap to put it away. */
@Composable
fun AssistantSheet(conversation: Conversation, onDismiss: () -> Unit, modifier: Modifier) {
    val active = conversation.phase != Phase.IDLE
    // Keep the last words up while it slides away.
    var last by remember { mutableStateOf(conversation) }
    if (active) last = conversation
    AnimatedVisibility(active, modifier, enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }) {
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
                }.heightIn(min = FADE + 290.dp).padding(start = 56.dp, end = ROBOT_ROOM, top = FADE, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.Bottom),
            ) {
                if (last.phase == Phase.REPLYING) {
                    if (last.heard.isNotEmpty()) Text(last.heard, color = Palette.Quiet, fontSize = 22.sp)
                    Text(
                        last.reply, fontFamily = DisplayFont, fontWeight = FontWeight.Medium,
                        fontSize = if (last.reply.length > 180) 28.sp else 38.sp, lineHeight = if (last.reply.length > 180) 38.sp else 48.sp,
                    )
                } else {
                    if (last.reply.isNotEmpty()) Text(last.reply, color = Palette.Quiet, fontSize = 24.sp, lineHeight = 32.sp)
                    Text(last.heard.ifEmpty { "Listening" }, fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 38.sp, lineHeight = 48.sp,
                        color = if (last.heard.isEmpty()) Palette.Quiet else Palette.Ink)
                }
            }
        }
    }
}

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
