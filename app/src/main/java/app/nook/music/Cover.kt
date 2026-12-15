package app.nook.music

import android.graphics.PixelFormat
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.ui.DisplayFont
import app.nook.ui.FloatingWindow

/** Hides a music app while it's being started, so it feels like Nook never left. Tap it to see what's behind. */
class Cover(private val app: NookApp) {
    private var shown: FloatingWindow? = null

    fun show(finding: String) {
        hide()
        app.covered.value = true
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE,
        ).apply { title = "Nook music" }
        shown = FloatingWindow.open(app, layout) {
            Column(Modifier.fillMaxSize().background(Color.Black).clickable(onClickLabel = "Show the music app") { hide() }.padding(64.dp),
                Arrangement.spacedBy(28.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Text("Finding $finding", color = Color.White, fontFamily = DisplayFont, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
        }
    }

    fun hide() {
        shown?.close()
        shown = null
        app.covered.value = false
    }
}
