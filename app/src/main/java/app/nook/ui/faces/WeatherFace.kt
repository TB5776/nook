package app.nook.ui.faces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import app.nook.R
import app.nook.data.Sky
import app.nook.data.Weather
import app.nook.ui.TextFont
import app.nook.ui.asText
import app.nook.ui.clockStyle
import kotlin.math.cos
import kotlin.math.sin

/** Like a Nest Hub: a large, light time in the middle with the weather under it, on a soft sky that matches outside. */
object WeatherFace : Face {
    override val id = "weather"
    override val name = "Weather"

    @Composable
    override fun Draw(data: FaceData, modifier: Modifier) {
        val w = data.weather
        val night = w?.isDay == false || (w == null && data.now.hour !in 7..18)
        val colours = sky(w?.sky, night)
        BoxWithConstraints(modifier.background(Brush.verticalGradient(colours)).drawBehind { glow(night) }) {
            val h = maxHeight
            val line = h * 0.06f
            val words = TextStyle(color = Color.White, fontFamily = TextFont, fontWeight = FontWeight.Normal,
                fontSize = line.asText(), lineHeight = (line * 1.2f).asText())
            Column(Modifier.align(Alignment.Center).padding(bottom = h * 0.04f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(data.time, style = clockStyle(h * 0.34f, 330, Color.White).copy(fontFeatureSettings = "pnum"), softWrap = false)
                Spacer(Modifier.height(h * 0.035f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (w == null) Text(if (data.city.isEmpty()) "Set your town in Nook settings" else "Weather unavailable", style = words)
                    else {
                        SkyIcon(w.sky, !w.isDay, Modifier.size(line * 1.3f))
                        Spacer(Modifier.width(line * 0.35f))
                        Text("${w.temperature}° ${w.sky.label(w.isDay)}", style = words, softWrap = false)
                    }
                }
            }
            data.nextAlarm?.let { at ->
                Row(Modifier.align(Alignment.BottomStart).padding(start = h * 0.055f, bottom = h * 0.05f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_alarm), null, Modifier.size(line * 0.95f), tint = Color.White)
                    Spacer(Modifier.width(line * 0.3f))
                    val suffix = if (data.look.twentyFourHour) "" else if (at.hour < 12) "am" else "pm"
                    Text(at.show(if (data.look.twentyFourHour) "H:mm" else "h:mm") + suffix, style = words.copy(fontSize = (line * 0.85f).asText()))
                }
            }
        }
    }

    /** Soft out-of-focus light over the sky, fixed so it doesn't wander from minute to minute. */
    private fun DrawScope.glow(night: Boolean) {
        val spots = listOf(
            Triple(0.12f, 0.2f, 0.22f), Triple(0.35f, 0.75f, 0.2f), Triple(0.62f, 0.15f, 0.16f),
            Triple(0.8f, 0.62f, 0.26f), Triple(0.95f, 0.18f, 0.14f), Triple(0.5f, 0.45f, 0.12f), Triple(0.2f, 0.9f, 0.15f),
        )
        val light = Color.White.copy(alpha = if (night) 0.07f else 0.16f)
        spots.forEach { (x, y, r) ->
            val c = Offset(size.width * x, size.height * y)
            val radius = size.height * r
            drawCircle(Brush.radialGradient(listOf(light, Color.Transparent), c, radius), radius, c)
        }
    }

    /** Dark enough throughout for white text. */
    internal fun sky(sky: Sky?, night: Boolean): List<Color> = when {
        night -> listOf(Color(0xFF0B1230), Color(0xFF27315C))
        sky == Sky.CLEAR || sky == null -> listOf(Color(0xFF2F78B8), Color(0xFF5A9CCB))
        sky == Sky.PARTLY -> listOf(Color(0xFF3A79AE), Color(0xFF6699C0))
        sky == Sky.SNOW -> listOf(Color(0xFF51657F), Color(0xFF6B7F98))
        sky == Sky.STORM -> listOf(Color(0xFF23283A), Color(0xFF4A4A66))
        else -> listOf(Color(0xFF3A4A5E), Color(0xFF5E7186))
    }
}

@Composable
fun SkyIcon(sky: Sky, night: Boolean, modifier: Modifier) = Canvas(modifier) {
    val u = size.minDimension
    val clear = sky == Sky.CLEAR
    if (clear || sky == Sky.PARTLY) {
        val centre = if (clear) Offset(u * 0.5f, u * 0.5f) else Offset(u * 0.64f, u * 0.36f)
        val r = if (clear) u * 0.24f else u * 0.17f
        if (night) moon(centre, r * 1.3f) else sun(centre, r)
    }
    if (clear) return@Canvas
    if (sky == Sky.FOG) {
        listOf(0.36f to 0.2f, 0.5f to 0.1f, 0.64f to 0.24f).forEach { (y, x) ->
            drawLine(Color.White, Offset(u * x, u * y), Offset(u * (1.06f - x), u * y), u * 0.065f, StrokeCap.Round)
        }
        return@Canvas
    }
    cloud(if (sky == Sky.PARTLY) 0.08f * u else -0.04f * u)
    when (sky) {
        Sky.RAIN -> for (i in 0..2) drawLine(Color(0xFF9CD3FF), Offset(u * (0.36f + i * 0.17f), u * 0.74f), Offset(u * (0.31f + i * 0.17f), u * 0.88f), u * 0.045f, StrokeCap.Round)
        Sky.SNOW -> for (i in 0..2) drawCircle(Color.White, u * 0.034f, Offset(u * (0.32f + i * 0.18f), u * (if (i == 1) 0.88f else 0.79f)))
        Sky.STORM -> drawPath(Path().apply {
            moveTo(u * 0.54f, u * 0.64f); lineTo(u * 0.41f, u * 0.82f); lineTo(u * 0.5f, u * 0.82f)
            lineTo(u * 0.45f, u * 0.97f); lineTo(u * 0.61f, u * 0.76f); lineTo(u * 0.52f, u * 0.76f); close()
        }, Color(0xFFFFD166))
        else -> Unit
    }
}

private fun DrawScope.sun(c: Offset, r: Float) {
    val gold = Color(0xFFFFD166)
    drawCircle(gold, r, c)
    for (i in 0 until 8) {
        val a = i * Math.PI.toFloat() / 4
        val d = Offset(cos(a), sin(a))
        drawLine(gold, c + d * (r * 1.4f), c + d * (r * 1.8f), r * 0.24f, StrokeCap.Round)
    }
}

private fun DrawScope.moon(c: Offset, r: Float) {
    val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
    val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c + Offset(r * 0.5f, -r * 0.35f), r * 0.85f)) }
    drawPath(Path.combine(PathOperation.Difference, full, bite), Color(0xFFF4EBCB))
}

private fun DrawScope.cloud(dy: Float) {
    val u = size.minDimension
    drawCircle(Color.White, u * 0.16f, Offset(u * 0.33f, u * 0.53f + dy))
    drawCircle(Color.White, u * 0.21f, Offset(u * 0.52f, u * 0.45f + dy))
    drawCircle(Color.White, u * 0.14f, Offset(u * 0.7f, u * 0.55f + dy))
    drawRoundRect(Color.White, Offset(u * 0.17f, u * 0.5f + dy), Size(u * 0.67f, u * 0.19f), androidx.compose.ui.geometry.CornerRadius(u * 0.095f))
}
