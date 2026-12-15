package app.nook.ui.faces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.nook.ui.DisplayFont

/** Four huge digits that fill the screen and lean on each other, each one outlined so the overlaps read. */
object DigitsFace : Face {
    override val id = "digits"
    override val name = "Digits"

    /** How much of each digit the next one covers. */
    private const val OVERLAP = 0.14f

    @Composable
    override fun Draw(data: FaceData, modifier: Modifier) {
        val ground = if (data.dark) Color(0xFF151515) else Color(0xFFF3F5F4)
        val ink = if (data.dark) Color(0xFFF2F2F2) else Color(0xFF169A72)
        val text = data.now.show(if (data.look.twentyFourHour) "HHmm" else "hhmm")
        val measurer = rememberTextMeasurer()
        val base = remember {
            TextStyle(
                fontFamily = DisplayFont, fontWeight = FontWeight(800), fontSize = 100.sp, lineHeight = 1.em,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            )
        }
        Canvas(modifier.background(ground)) {
            // Size the digits from a trial run at 100sp, so all four just overflow the width a little.
            val trial = text.map { measurer.measure(it.toString(), base).size }
            val trialWidth = trial.sumOf { it.width } - trial.dropLast(1).sumOf { it.width } * OVERLAP
            val trialHeight = trial.maxOf { it.height }
            val k = minOf(size.width * 1.04f / trialWidth, size.height * 1.12f / trialHeight)
            val style = base.copy(fontSize = 100.sp * k)
            val laid = text.map { measurer.measure(it.toString(), style) }
            val total = laid.sumOf { it.size.width } - laid.dropLast(1).sumOf { it.size.width } * OVERLAP
            var x = (size.width - total) / 2
            val edge = Stroke(width = style.fontSize.toPx() * 0.05f)
            laid.forEach { digit ->
                val at = Offset(x, (size.height - digit.size.height) / 2)
                // The outline in the background colour cuts the digit underneath, then the digit goes on top.
                drawText(digit, ground, at, drawStyle = edge)
                drawText(digit, ink, at, drawStyle = Fill)
                x += digit.size.width * (1 - OVERLAP)
            }
        }
    }
}
