package app.nook.ui.faces

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Drawn when there are no photos: hills by day or by night. The sheep crosses the far hill once an hour.
 * With [textInSky], the day sky is deeper and clear where the words go, so white text can be read on it.
 */
@Composable
fun Meadow(night: Boolean, textInSky: Boolean, modifier: Modifier) = BoxWithConstraints(modifier) {
    // Each on its own layer, so only the little square with the sheep in it is drawn again as it walks.
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        sky(night, textInSky)
        hill(Far, if (night) Color(0xFF2B4A5C) else if (textInSky) Color(0xFF578B45) else Color(0xFFA3C76D))
    }
    Sheep(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), night)
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        hill({ u -> 0.75f + 0.06f * cos(u * 5.2f + 1.2f) }, if (night) Color(0xFF1C3746) else if (textInSky) Color(0xFF487E3E) else Color(0xFF6A9C48))
        // Deep enough for white text to be read on it.
        hill({ u -> 0.80f - 0.085f * cos(u * 3.6f) }, if (night) Color(0xFF10242F) else Color(0xFF3B7038))
    }
}

private val Far = { u: Float -> 0.685f - 0.035f * sin(u * 4.2f + 0.2f) - 0.012f * sin(u * 9f) }

private fun DrawScope.sky(night: Boolean, textInSky: Boolean) {
    val w = size.width
    val h = size.height
    if (night) {
        drawRect(Brush.verticalGradient(0f to Color(0xFF0A1230), 0.7f to Color(0xFF2C3B6E)))
        val random = Random(7)
        repeat(70) {
            drawCircle(Color.White.copy(alpha = 0.25f + random.nextFloat() * 0.6f), h * (0.0012f + random.nextFloat() * 0.0018f),
                Offset(random.nextFloat() * w, random.nextFloat() * h * 0.58f))
        }
        val moon = Offset(w * 0.76f, h * 0.2f)
        drawCircle(Brush.radialGradient(listOf(Color(0x40DDE6FF), Color.Transparent), moon, h * 0.26f), h * 0.26f, moon)
        val r = h * 0.07f
        drawPath(Path.combine(PathOperation.Difference,
            Path().apply { addOval(Rect(moon, r)) },
            Path().apply { addOval(Rect(moon + Offset(r * 0.5f, -r * 0.3f), r * 0.86f)) }), Color(0xFFF3EFD9))
    } else {
        if (textInSky) {
            drawRect(Brush.verticalGradient(0f to Color(0xFF2467AB), 0.72f to Color(0xFF6FAEDB)))
            cloud(Offset(w * 0.87f, h * 0.17f), h * 0.11f, 0.85f)
            cloud(Offset(w * 0.93f, h * 0.42f), h * 0.06f, 0.5f)
        } else {
            drawRect(Brush.verticalGradient(0f to Color(0xFF4E9BD8), 0.72f to Color(0xFFCBE7F5)))
            cloud(Offset(w * 0.13f, h * 0.19f), h * 0.11f, 0.8f)
            cloud(Offset(w * 0.62f, h * 0.15f), h * 0.16f, 0.95f)
            cloud(Offset(w * 0.9f, h * 0.36f), h * 0.08f, 0.6f)
        }
    }
}

private fun DrawScope.hill(top: (Float) -> Float, color: Color) {
    drawPath(Path().apply {
        moveTo(0f, size.height)
        for (i in 0..160) lineTo(size.width * i / 160f, size.height * top(i / 160f))
        lineTo(size.width, size.height)
        close()
    }, color)
}

private fun DrawScope.cloud(centre: Offset, r: Float, alpha: Float) {
    val shape = Path()
    fun add(other: Path) { shape.op(shape, other, PathOperation.Union) }
    fun puff(dx: Float, dy: Float, s: Float) = add(Path().apply { addOval(Rect(centre + Offset(dx * r, dy * r), s * r)) })
    puff(-1.05f, 0.25f, 0.55f)
    puff(0f, -0.1f, 0.9f)
    puff(1f, 0.32f, 0.48f)
    add(Path().apply { addRect(Rect(centre.x - 1.05f * r, centre.y + 0.2f * r, centre.x + r, centre.y + 0.8f * r)) })
    drawPath(shape, Color.White.copy(alpha = alpha))
}

/** How far into the hour it is, in seconds, many times a second. */
@Composable
private fun secondsIntoHour() = produceState(secondsNow()) {
    while (true) {
        // Waiting for a frame means it stops along with the screen.
        withInfiniteAnimationFrameMillis { value = secondsNow() }
        delay(33)
    }
}

private fun secondsNow() = LocalTime.now().let { it.minute * 60 + it.second + it.nano / 1e9 }

/** Ambles along without ever jumping, and puts its head down to graze every other minute. */
@Composable
private fun Sheep(w: Float, h: Float, night: Boolean) {
    val time = secondsIntoHour()
    val s = h * 0.022f
    val side = s * 5f
    val wool = if (night) Color(0xFFB9C4D6) else Color(0xFFFFFDF6)
    val face = if (night) Color(0xFF1A2432) else Color(0xFF3B3631)
    Canvas(Modifier.size(with(LocalDensity.current) { side.toDp() }).graphicsLayer {
        // Off one edge at the top of the hour and off the other by the next.
        val u = (-0.03 + 1.06 * time.value / 3600).toFloat()
        translationX = w * u - side / 2
        translationY = h * Far(u) - side * 0.8f
        transformOrigin = TransformOrigin(0.5f, 0.8f)
        rotationZ = atan((Far(u + 0.01f) - Far(u - 0.01f)) * h / (0.02f * w)) * 180f / PI.toFloat()
    }) {
        val t = time.value
        val step = (t % 3.2 / 3.2 * 2 * PI).toFloat()
        val minute = t % 120
        // Two seconds to lower its head, and two to lift it.
        val down = FastOutSlowInEasing.transform(if (minute < 60) (minute / 2).toFloat().coerceAtMost(1f) else (1 - (minute - 60) / 2).toFloat().coerceAtLeast(0f))
        translate(side / 2, side * 0.8f) {
            listOf(-0.55f to 0f, -0.25f to PI.toFloat(), 0.3f to PI.toFloat(), 0.6f to 0f).forEach { (x, phase) ->
                val forward = 0.16f * sin(step + phase)
                val lift = 0.12f * cos(step + phase).coerceAtLeast(0f)
                drawLine(face, Offset(x * s, -0.7f * s), Offset((x + forward) * s, (0.1f - lift) * s), s * 0.14f)
            }
            val bob = 0.03f * cos(step * 2)
            for ((x, y) in listOf(-0.6f to -1f, -0.2f to -1.25f, 0.25f to -1.25f, 0.6f to -1f, 0f to -0.85f)) drawCircle(wool, s * 0.5f, Offset(x * s, (y + bob) * s))
            val head = Offset((1.2f + 0.05f * down) * s, (-1.4f + 1.05f * down + bob) * s)
            drawLine(wool, Offset(0.75f * s, (-1.05f + bob) * s), head, s * 0.4f, StrokeCap.Round)
            drawOval(face, head - Offset(0.28f * s, 0.24f * s), Size(0.66f * s, 0.48f * s))
        }
    }
}
