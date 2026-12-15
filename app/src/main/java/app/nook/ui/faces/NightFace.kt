package app.nook.ui.faces

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import app.nook.R
import app.nook.ui.TextFont
import app.nook.ui.asText
import app.nook.ui.clockStyle

/**
 * Plain red on black for a dark bedroom, as red light disturbs sleep the least. It takes over from the chosen face
 * at night, so it isn't one of [Faces].
 */
@Composable
fun NightFace(data: FaceData, alarm: String?, modifier: Modifier) = BoxWithConstraints(modifier.background(Color.Black), Alignment.Center) {
    val h = maxHeight
    val red = Color(0xFFFF3B30)
    val dim = Color(0xFFC9372D)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(data.now.show("EEEE d MMMM"), color = dim, fontFamily = TextFont, fontWeight = FontWeight.Medium, fontSize = (h * 0.05f).asText())
        Text(data.time, Modifier.padding(vertical = h * 0.03f), style = clockStyle(h * 0.42f, 600, red), softWrap = false)
        // Takes up its space either way, so the clock doesn't move when an alarm is set.
        Row(Modifier.height(h * 0.07f), Arrangement.spacedBy(h * 0.016f), Alignment.CenterVertically) {
            if (alarm != null) {
                Icon(painterResource(R.drawable.ic_alarm), null, Modifier.size(h * 0.045f), tint = dim)
                Text(alarm, color = dim, fontFamily = TextFont, fontWeight = FontWeight.Medium, fontSize = (h * 0.045f).asText())
            }
        }
    }
}
