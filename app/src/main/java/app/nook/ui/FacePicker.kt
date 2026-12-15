package app.nook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.data.ClockLook
import app.nook.data.ClockPlace
import app.nook.data.ClockSize
import app.nook.ui.faces.Face
import app.nook.ui.faces.FaceData
import app.nook.ui.faces.LocalClockMover
import app.nook.ui.faces.Faces
import app.nook.ui.faces.PhotoFace
import kotlinx.coroutines.launch

/**
 * Swipe through the faces and adjust them, with the preview changing as you go. Tap one to use it.
 * At an [open] of 0 the current face exactly fills the screen, and as it goes to 1 that shrinks back into the row.
 */
@Composable
fun FacePicker(data: FaceData, current: String, onLook: (ClockLook) -> Unit, onPickPhotos: () -> Unit, open: State<Float>, onPick: (Face) -> Unit) {
    val pager = rememberPagerState(Faces.all.indexOfFirst { it.id == current }.coerceAtLeast(0)) { Faces.all.size }
    val scope = rememberCoroutineScope()
    val look = data.look
    BoxWithConstraints(Modifier.fillMaxSize().blocksTouches()) {
        val width = maxWidth * SHARE
        val height = maxHeight * SHARE
        val edge = maxWidth * ((1 - SHARE) / 2)
        // Leaving without picking what's in the middle, there's nothing to zoom back into.
        val matches = Faces.all[pager.currentPage].id == current
        val ground = Palette.Ground
        Box(Modifier.fillMaxSize().drawBehind { drawRect(ground, alpha = if (matches) 1f else open.value) })
        val around = Modifier.graphicsLayer { alpha = ((open.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }
        Column(Modifier.fillMaxSize().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalPager(
                pager, pageSize = PageSize.Fixed(width), pageSpacing = 28.dp,
                contentPadding = PaddingValues(horizontal = edge),
                modifier = Modifier.graphicsLayer {
                    if (!matches) { alpha = open.value; return@graphicsLayer }
                    val full = 1 / SHARE
                    val scale = full + (1 - full) * open.value
                    scaleX = scale
                    scaleY = scale
                    // From the middle of the screen to the middle of the row.
                    translationY = (1 - open.value) * (full * height.toPx() / 2 - (32.dp.toPx() + size.height / 2))
                },
            ) { page ->
                val face = Faces.all[page]
                Box(Modifier.size(width, height).graphicsLayer {
                    shape = RoundedCornerShape(28.dp * open.value)
                    clip = true
                }.clickable(null, null, onClickLabel = "Use ${face.name}") {
                    if (page == pager.currentPage) onPick(face) else scope.launch { pager.animateScrollToPage(page) }
                }) {
                    // Only the face in the middle lets its clock be dragged; the ones beside it are just to look at.
                    val mover: ((Float, Float) -> Unit)? = if (page == pager.currentPage) { x, y -> onLook(look.copy(x = x, y = y)) } else null
                    CompositionLocalProvider(LocalClockMover provides mover) { face.Draw(data.copy(preview = true), Modifier.fillMaxSize()) }
                }
            }
            val shown = Faces.all[pager.currentPage]
            Row(around.width(width).padding(top = 18.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(shown.name, fontSize = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Button({ onPick(shown) }, Modifier.height(56.dp)) { Text("Use this face", fontSize = 18.sp) }
            }
            Column(around.padding(top = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                if (shown == PhotoFace) Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    Choices(ClockSize.entries, look.size, { it.label }) { onLook(look.copy(size = it)) }
                    Choices(ClockPlace.entries, look.place.takeIf { look.x == null }, { it.label }) { onLook(look.copy(place = it, x = null, y = null)) }
                }
                if (shown == PhotoFace) Text("Or drag the clock in the picture to put it anywhere.", color = Palette.Quiet, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Toggle("24-hour clock", look.twentyFourHour) { onLook(look.copy(twentyFourHour = it)) }
                    if (shown == PhotoFace) {
                        Toggle("Weather", look.showWeather) { onLook(look.copy(showWeather = it)) }
                        Toggle("Date", look.showDate) { onLook(look.copy(showDate = it)) }
                        FilledTonalButton(onPickPhotos, Modifier.height(56.dp)) { Text("Choose photos", fontSize = 18.sp) }
                    }
                }
            }
        }
    }
}

/** How much of the screen each preview takes up, both ways. */
private const val SHARE = 0.56f
