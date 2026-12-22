package app.nook.ui.faces

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.vector.PathParser

/** Fat, round digits in two blues on black. Neighbours overlap, and turn paler where they do. */
object BubbleFace : Face {
    override val id = "bubble"
    override val name = "Bubble"

    private val blue = Color(0xFF0A7CFF)
    private val cyan = Color(0xFF5CDFFA)
    private val both = Color(0xFF9BE6FB)

    /**
     * Each digit as the line a fat round pen follows, 1 tall. They're drawn rather than set in Nook's typeface, whose
     * digits fill in when they're made this heavy: a 5 turns into a 6.
     */
    private val strokes = listOf(
        "M.3,0 C.5,0 .6,.2 .6,.5 C.6,.8 .5,1 .3,1 C.1,1 0,.8 0,.5 C0,.2 .1,0 .3,0 Z",
        "M0,.21 L.27,0 L.27,1",
        "M.02,.24 C.05,.09 .17,0 .31,0 C.47,0 .59,.11 .59,.27 C.59,.41 .51,.51 .39,.63 L.02,1 L.6,1",
        "M.03,.17 C.08,.06 .18,0 .3,0 C.45,0 .56,.09 .56,.23 C.56,.37 .45,.46 .27,.46 C.47,.46 .6,.56 .6,.73 C.6,.89 .47,1 .3,1 C.16,1 .05,.94 0,.81",
        "M.52,1 L.52,0 L0,.73 L.68,.73",
        "M.54,0 L.12,0 L.07,.46 C.14,.42 .22,.4 .31,.4 C.48,.4 .6,.52 .6,.69 C.6,.87 .47,1 .29,1 C.16,1 .06,.95 0,.85",
        "M.42,0 C.25,.2 0,.44 0,.69 C0,.87 .13,1 .3,1 C.47,1 .6,.87 .6,.69 C.6,.51 .47,.39 .3,.39 C.14,.39 .02,.51 0,.66",
        "M0,0 L.58,0 L.2,1",
        "M.3,0 C.45,0 .55,.1 .55,.23 C.55,.37 .45,.46 .3,.46 C.15,.46 .05,.37 .05,.23 C.05,.1 .15,0 .3,0 Z " +
            "M.3,.46 C.48,.46 .6,.57 .6,.73 C.6,.89 .48,1 .3,1 C.12,1 0,.89 0,.73 C0,.57 .12,.46 .3,.46 Z",
        "M.18,1 C.35,.8 .6,.56 .6,.31 C.6,.13 .47,0 .3,0 C.13,0 0,.13 0,.31 C0,.49 .13,.61 .3,.61 C.46,.61 .58,.49 .6,.34",
    )

    // All as a share of the height of a digit's line.
    private const val PEN = 0.25f
    private const val OVERLAP = 0.16f
    /** Between the hour and the minutes. Narrower than the dots, so they sit on the digits either side. */
    private const val GAP = 0.16f
    private const val DOT = 0.14f
    /** Four 0s, the widest an ordinary time gets. */
    private const val WIDEST = 4 * (0.6f + PEN) - 2 * OVERLAP + GAP

    private class Layout(val digits: List<Path>, val shared: List<Path>, val dots: List<Offset>, val dot: Float)

    @Composable
    override fun Draw(data: FaceData, modifier: Modifier) {
        val hour = data.now.show(if (data.look.twentyFourHour) "HH" else "h")
        val minute = data.now.show("mm")
        BoxWithConstraints(modifier.background(Color.Black)) {
            val width = constraints.maxWidth.toFloat()
            val height = constraints.maxHeight.toFloat()
            val laid = remember(hour, minute, width, height) { layOut(hour, minute, width, height) }
            Canvas(Modifier.fillMaxSize()) {
                // Counted from the right, so the last digit is always cyan, whether or not the hour has two.
                laid.digits.forEachIndexed { i, digit -> drawPath(digit.asComposePath(), if ((laid.digits.size - i) % 2 == 1) cyan else blue) }
                laid.shared.forEach { drawPath(it.asComposePath(), both) }
                laid.dots.forEach { drawCircle(Color.White, laid.dot, it) }
            }
        }
    }

    private fun layOut(hour: String, minute: String, width: Float, height: Float): Layout {
        // One size for every time, so the digits don't grow and shrink from one minute to the next.
        val tall = minOf(height * 0.62f / (1 + PEN), width * 0.84f / WIDEST)
        var x = 0f
        var middle = 0f
        val digits = (hour + minute).mapIndexed { i, c ->
            val path = digit(c, tall)
            val box = RectF().also { path.computeBounds(it, true) }
            if (i == hour.length) { middle = x + tall * GAP / 2; x += tall * GAP } else if (i > 0) x -= tall * OVERLAP
            path.offset(x - box.left, 0f)
            x += box.width()
            path
        }
        val left = (width - x) / 2
        val top = (height - tall) / 2
        digits.forEach { it.offset(left, top) }
        val shared = digits.zipWithNext { a, b -> Path().apply { op(a, b, Path.Op.INTERSECT) } }
        return Layout(digits, shared, listOf(0.24f, 0.76f).map { Offset(left + middle, top + tall * it) }, tall * DOT)
    }

    /** The shape the pen leaves, with its line starting at y = 0. */
    private fun digit(c: Char, tall: Float): Path {
        val line = PathParser().parsePathString(strokes[c.digitToInt()]).toPath().asAndroidPath()
        line.transform(Matrix().apply { setScale(tall, tall) })
        val pen = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = tall * PEN
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        return Path().also { pen.getFillPath(line, it) }
    }
}
