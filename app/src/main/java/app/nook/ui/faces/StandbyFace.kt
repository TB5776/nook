package app.nook.ui.faces

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.nook.ui.TextFont
import app.nook.ui.asText
import app.nook.ui.clockStyle

/** Oversized blue digits on black, like a bedside clock: the time on the left, the month on the right. */
object StandbyFace : Face {
    override val id = "standby"
    override val name = "Standby"

    private val blue = Color(0xFF5AA9FF)
    private val pale = Color(0xFFBBDCFF)
    private val dim = Color(0xFF7F97B2)

    @Composable
    override fun Draw(data: FaceData, modifier: Modifier) {
        BoxWithConstraints(modifier.background(Color.Black)) {
            val h = maxHeight
            Row(Modifier.fillMaxSize().padding(horizontal = h * 0.1f), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(data.now.show(if (data.look.twentyFourHour) "HH" else "h"), style = clockStyle(h * 0.46f, 700, blue).copy(lineHeight = 0.84.em))
                    Text(data.now.show("mm"), style = clockStyle(h * 0.46f, 700, pale).copy(lineHeight = 0.84.em))
                }
                Month(data, h.value)
            }
        }
    }

    @Composable
    private fun Month(data: FaceData, height: Float) {
        val cell = (height * 0.098f).dp
        val text = (height * 0.04f).dp.asText()
        val first = data.now.toLocalDate().withDayOfMonth(1)
        val lead = first.dayOfWeek.value - 1
        Column(Modifier.width(cell * 7)) {
            Text(data.now.show("MMMM"), color = blue, fontFamily = TextFont, fontWeight = FontWeight.SemiBold,
                fontSize = (height * 0.055f).dp.asText(), modifier = Modifier.padding(start = cell * 0.25f, bottom = cell * 0.3f))
            Row { "MTWTFSS".forEach { Cell(it.toString(), dim, text, cell) } }
            for (week in 0 until (lead + first.lengthOfMonth() + 6) / 7) Row {
                for (column in 0..6) {
                    val day = week * 7 + column - lead + 1
                    val today = day == data.now.dayOfMonth
                    Cell(if (day in 1..first.lengthOfMonth()) "$day" else "", if (today) Color.Black else Color.White, text, cell, today)
                }
            }
        }
    }

    @Composable
    private fun Cell(label: String, color: Color, size: androidx.compose.ui.unit.TextUnit, cell: androidx.compose.ui.unit.Dp, marked: Boolean = false) {
        Box(
            Modifier.size(cell).padding(cell * 0.06f)
                .background(if (marked) blue else Color.Transparent, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = color, fontFamily = TextFont, fontSize = size, textAlign = TextAlign.Center,
                fontWeight = if (marked) FontWeight.SemiBold else FontWeight.Medium)
        }
    }
}
