package app.nook.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import app.nook.Conversation
import app.nook.Phase
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.delay
import kotlin.math.floor

/** What Nook's robot is up to. Each has its own face and way of moving. */
enum class Mood { IDLE, WAVING, LISTENING, THINKING, TALKING, HAPPY, SAD, SLEEPING }

// The robot is pixel art, 36 by 30 pixels, drawn from rectangles so it stays crisp at any size.
private const val W = 36
private const val H = 30

private val Outline = Color(0xFF1B1814)
private val Cream = Color(0xFFEDE5D3)
private val Shade = Color(0xFFC7BCA8)
private val Orange = Color(0xFFE8622C)
private val Ridge = Color(0xFFA8401A)
private val Shine = Color(0xFFF39A6B)
private val Screen = Color(0xFF15120F)
private val Eye = Color(0xFFF3EBD9)
private val Coil = Color(0xFF8A847A)
private val CoilDark = Color(0xFF4A4641)
private val Glove = Color(0xFFF6F2EA)

private class Px(val x: Int, val y: Int, val w: Int, val h: Int, val c: Color)

private fun MutableList<Px>.px(x: Int, y: Int, w: Int, h: Int, c: Color) { add(Px(x, y, w, h, c)) }

private fun MutableList<Px>.coil(x: Int, from: Int, to: Int) { for (y in from..to) px(x, y, 3, 1, if ((y - from) % 2 == 0) Coil else CoilDark) }

/** A mitten: a big white hand with a thumb and the line between the fingers. */
private fun MutableList<Px>.glove(x: Int, y: Int, thumbLeft: Boolean) {
    px(x - 1, y - 1, 7, 6, Outline); px(if (thumbLeft) x - 2 else x + 5, y, 2, 3, Outline)
    px(x, y, 5, 4, Glove); px(if (thumbLeft) x - 1 else x + 5, y + 1, 1, 1, Glove)
    px(x, y + 3, 5, 1, Shade); px(x + 2, y + 1, 1, 2, Shade)
}

/** One frame. [t] counts ticks of [TICK_MS], and everything that moves is worked out from it. */
private fun frame(mood: Mood, t: Int): List<Px> = buildList {
    val bob = when (mood) {
        Mood.IDLE, Mood.WAVING -> (t / 5) % 2
        Mood.LISTENING -> (t / 3) % 2
        Mood.TALKING -> (t / 4) % 2
        Mood.HAPPY -> (t / 2) % 2
        Mood.SLEEPING -> (t / 12) % 2
        Mood.THINKING, Mood.SAD -> 1
    }
    val b = bob
    // Legs and shoes stay on the ground while the body bobs.
    coil(12, 20 + b, 25); coil(21, 20 + b, 25)
    px(10, 26, 7, 4, Outline); px(11, 26, 5, 3, Glove); px(11, 28, 5, 1, Shade)
    px(20, 26, 7, 4, Outline); px(21, 26, 5, 3, Glove); px(21, 28, 5, 1, Shade)
    // Left arm hangs down.
    coil(4, 11 + b, 18 + b); glove(3, 19 + b, thumbLeft = false)
    // Right arm waves, or hangs down too.
    val waving = mood == Mood.WAVING || mood == Mood.HAPPY && (t / 8) % 3 == 0
    if (waving) {
        val swing = (t / 2) % 2
        coil(29, 7 + b, 11 + b); glove(29 + swing, 2 + b, thumbLeft = true)
        // Little motion marks beside the hand, as in the drawing, flickering with the wave.
        if (swing == 0) { px(35, 0, 1, 2, Orange); px(35, 4, 1, 1, Orange) }
    } else { coil(29, 11 + b, 18 + b); glove(29, 19 + b, thumbLeft = true) }
    // The dial on top. Its ridges run round while it's thinking.
    val spin = if (mood == Mood.THINKING) t % 10 else 0
    px(20, 0 + b, 10, 1, Outline); px(19, 1 + b, 12, 5, Outline); px(20, 1 + b, 10, 4, Orange); px(21, 1 + b, 8, 1, Shine)
    for (i in 0 until 5) { val x = 20 + (i * 2 + spin) % 10; px(x, 3 + b, 1, 2, Ridge) }
    // The body: a rounded box, shaded down its left side, with a slot on top.
    px(8, 5 + b, 20, 15, Outline); px(7, 6 + b, 22, 13, Outline)
    px(9, 6 + b, 18, 13, Cream); px(8, 7 + b, 20, 11, Cream)
    px(8, 7 + b, 3, 11, Shade); px(12, 7 + b, 4, 1, CoilDark)
    // The screen it looks out of.
    px(14, 9 + b, 11, 8, Screen); px(13, 10 + b, 13, 6, Screen)
    face(mood, t, b)
}

private fun MutableList<Px>.face(mood: Mood, t: Int, b: Int) {
    val blink = mood in setOf(Mood.IDLE, Mood.WAVING, Mood.LISTENING, Mood.TALKING) && t % 34 >= 32
    fun eyes(x1: Int, x2: Int, y: Int, w: Int, h: Int) { px(x1, y + b, w, h, Eye); px(x2, y + b, w, h, Eye) }
    when {
        blink -> eyes(16, 21, 13, 2, 1)
        mood == Mood.LISTENING -> eyes(16, 21, 10, 2, 5)
        // Looking up and away while it works something out.
        mood == Mood.THINKING -> eyes(17, 22, 10, 2, 2)
        mood == Mood.TALKING -> {
            eyes(16, 21, 11, 2, 3)
            if ((t * 7) % 5 < 3) px(18, 15 + b, 3, 1, Eye)
        }
        mood == Mood.HAPPY -> for (x in listOf(15, 20)) { px(x, 13 + b, 1, 1, Eye); px(x + 1, 12 + b, 2, 1, Eye); px(x + 3, 13 + b, 1, 1, Eye) }
        mood == Mood.SAD -> {
            eyes(16, 21, 12, 2, 2)
            px(18, 15 + b, 3, 1, Eye); px(17, 16 + b, 1, 1, Eye); px(21, 16 + b, 1, 1, Eye)
        }
        mood == Mood.SLEEPING -> eyes(15, 20, 13, 3, 1)
        else -> eyes(16, 21, 11, 2, 4)
    }
}

private const val TICK_MS = 120L

/**
 * Nook's robot. It keeps moving on its own: bobbing, blinking, waving, its dial turning while it thinks. With the
 * system's animations turned off it holds still.
 */
@Composable
fun Robot(mood: Mood, modifier: Modifier = Modifier) {
    var t by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(TICK_MS); t++ } }
    val context = LocalContext.current
    // Animations turned off in the system's settings: hold still.
    val still = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val pixels = remember(mood, t) { frame(mood, if (still) 0 else t) }
    Canvas(modifier.clearAndSetSemantics { }) {
        // Whole device pixels per robot pixel where there's room, so the edges stay sharp.
        val unit = (size.width / W).coerceAtMost(size.height / H).let { if (it >= 2f) floor(it) else it }
        val left = floor((size.width - unit * W) / 2)
        val top = floor(size.height - unit * H)
        for (p in pixels) drawRect(p.c, Offset(left + p.x * unit, top + p.y * unit), Size(p.w * unit, p.h * unit))
    }
}

/** The one easing curve for anything that moves: quick to start, gentle to land. */
val Settle = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

// Replies that mean Nook couldn't help get a sorry face rather than a happy one.
private val GLUM = Regex("""\b(sorry|couldn't|can't|cannot|didn't catch|not sure|went wrong|isn't online|no music app|don't know)\b""", RegexOption.IGNORE_CASE)

/**
 * The robot that lives in the bottom corner. Small on the clock, asleep at night, and it grows while Nook listens,
 * waving hello, then watching, thinking, talking, and pleased (or sorry) with how it went.
 */
@Composable
fun CornerRobot(conversation: Conversation, home: Boolean, night: Boolean, modifier: Modifier = Modifier) {
    val active = conversation.phase != Phase.IDLE
    var mood by remember { mutableStateOf(Mood.IDLE) }
    LaunchedEffect(conversation.phase, conversation.reply) {
        when (conversation.phase) {
            Phase.IDLE -> mood = if (night) Mood.SLEEPING else Mood.IDLE
            Phase.LISTENING -> if (conversation.reply.isEmpty()) { mood = Mood.WAVING; delay(1_400); mood = Mood.LISTENING } else mood = Mood.LISTENING
            Phase.THINKING -> mood = Mood.THINKING
            Phase.REPLYING -> {
                mood = Mood.TALKING
                delay((conversation.reply.length * 55L).coerceIn(1_200L, 7_000L))
                mood = if (GLUM.containsMatchIn(conversation.reply)) Mood.SAD else Mood.HAPPY
            }
        }
    }
    LaunchedEffect(night, active) { if (!active) mood = if (night) Mood.SLEEPING else Mood.IDLE }
    val width by animateDpAsState(if (active) 300.dp else 88.dp, tween(420, easing = Settle), label = "robot")
    AnimatedVisibility(active || home, modifier, enter = fadeIn(tween(300, easing = Settle)), exit = fadeOut(tween(200, easing = Settle))) {
        Robot(mood, Modifier.padding(end = 32.dp, bottom = 24.dp).size(width, width * H / W).alpha(if (night && !active) 0.45f else 1f))
    }
}
