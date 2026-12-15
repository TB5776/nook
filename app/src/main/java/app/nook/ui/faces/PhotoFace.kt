package app.nook.ui.faces

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import app.nook.data.ClockLook
import app.nook.data.ClockPlace
import app.nook.data.ClockSize
import app.nook.ui.TextFont
import app.nook.ui.asText
import app.nook.ui.clockStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The user's photos, or a drawn landscape, with the weather, time and date wherever they like them. */
object PhotoFace : Face {
    override val id = "photo"
    override val name = "Photo"

    /** The last photo drawn, so the picker opens with it already there. */
    private var latest: Pair<String, ImageBitmap>? = null

    private const val MINUTES_PER_PHOTO = 10

    @Composable
    override fun Draw(data: FaceData, modifier: Modifier) {
        val context = LocalContext.current
        val slot = (data.now.toLocalDate().toEpochDay() * 1440 + data.now.hour * 60 + data.now.minute) / MINUTES_PER_PHOTO
        val uri = data.photos.takeIf { it.isNotEmpty() }?.let { it[(slot % it.size).toInt()] }
        var picture by remember { mutableStateOf(latest?.takeIf { it.first == uri }?.second) }
        LaunchedEffect(uri) {
            // Keep the old photo up until the next one is ready.
            picture = uri?.let { address ->
                load(context, address, if (data.preview) 480 else 1280)?.also { if (!data.preview) latest = address to it }
            }
        }
        BoxWithConstraints(modifier) {
            val h = maxHeight
            val mover = LocalClockMover.current
            // Where the words are while being dragged, before they're let go and saved.
            var held by remember { mutableStateOf<Offset?>(null) }
            val spot = held ?: spot(data.look)
            val now by rememberUpdatedState(spot)
            var block by remember { mutableStateOf(IntSize.Zero) }
            val room = IntSize(constraints.maxWidth, constraints.maxHeight)
            Crossfade(picture, Modifier.fillMaxSize(), tween(1_500), label = "photo") { shown ->
                if (shown == null) Meadow(data.dark, textInSky = spot.y < 0.6f, Modifier.fillMaxSize())
                else {
                    Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    // Keeps the text readable over a bright picture.
                    Box(Modifier.fillMaxSize().background(shade(spot.y)))
                }
            }
            val across = when {
                spot.x < 0.34f -> Alignment.Start
                spot.x > 0.66f -> Alignment.End
                else -> Alignment.CenterHorizontally
            }
            val drag = if (mover == null) Modifier else Modifier.pointerInput(mover, room) {
                detectDragGestures(
                    onDragStart = { held = now },
                    onDragEnd = { held?.let { mover(it.x, it.y) }; held = null },
                    onDragCancel = { held = null },
                ) { change, by ->
                    change.consume()
                    val from = held ?: now
                    // The words can travel the room they don't take up themselves.
                    val travelX = (room.width - block.width).toFloat()
                    val travelY = (room.height - block.height).toFloat()
                    held = Offset(
                        if (travelX > 0) (from.x + by.x / travelX).coerceIn(0f, 1f) else from.x,
                        if (travelY > 0) (from.y + by.y / travelY).coerceIn(0f, 1f) else from.y,
                    )
                }
            }
            Words(
                data, h, across,
                Modifier.align(BiasAlignment(spot.x * 2 - 1, spot.y * 2 - 1)).onSizeChanged { block = it }.then(drag)
                    .padding(horizontal = h * 0.065f, vertical = h * 0.06f),
            )
        }
    }

    /** Where the words go, as fractions of the room across and down: dragged there, or one of the set places. */
    private fun spot(look: ClockLook): Offset = if (look.x != null && look.y != null) Offset(look.x, look.y) else when (look.place) {
        ClockPlace.BOTTOM_LEFT -> Offset(0f, 1f)
        ClockPlace.BOTTOM_CENTRE -> Offset(0.5f, 1f)
        ClockPlace.CENTRE -> Offset(0.5f, 0.5f)
        ClockPlace.TOP_LEFT -> Offset(0f, 0f)
    }

    @Composable
    private fun Words(data: FaceData, h: Dp, across: Alignment.Horizontal, modifier: Modifier) {
        val digits = h * when (data.look.size) { ClockSize.SMALL -> 0.12f; ClockSize.MEDIUM -> 0.19f; ClockSize.LARGE -> 0.3f }
        // The small lines grow too, but not as fast, so they never compete with the time.
        val line = h * when (data.look.size) { ClockSize.SMALL -> 0.04f; ClockSize.MEDIUM -> 0.048f; ClockSize.LARGE -> 0.058f }
        val shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), blurRadius = 12f)
        val small = TextStyle(color = Color.White, fontFamily = TextFont, fontWeight = FontWeight.Medium,
            fontSize = line.asText(), lineHeight = (line * 1.2f).asText(), shadow = shadow)
        // Like a Nest Hub: the date on top, then the time with the weather and air beside it.
        Column(modifier, horizontalAlignment = across, verticalArrangement = Arrangement.spacedBy(line * 0.15f)) {
            if (data.look.showDate) Text(data.now.show("EEE, MMM d"), style = small, modifier = Modifier.padding(start = line * 0.1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Proportional figures, so a leading 1 still lines up with the date above.
                Text(data.time, style = clockStyle(digits, 500, Color.White).copy(fontFeatureSettings = "pnum", shadow = shadow), softWrap = false)
                val w = data.weather
                if (data.look.showWeather && w != null) Column(
                    Modifier.padding(start = digits * 0.22f),
                    verticalArrangement = Arrangement.spacedBy(line * 0.25f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SkyIcon(w.sky, !w.isDay, Modifier.size(line * 1.5f))
                        Spacer(Modifier.width(line * 0.3f))
                        Text("${w.temperature}°", style = small.copy(fontSize = (line * 1.45f).asText(), lineHeight = (line * 1.6f).asText()), softWrap = false)
                    }
                    w.aqi?.let { Air(it, line) }
                }
            }
        }
    }

    /** The air quality index in a pill coloured by how good it is. */
    @Composable
    private fun Air(aqi: Int, line: Dp) {
        val (fill, ink) = airColours(aqi)
        Text(
            "$aqi AQI", color = ink, fontFamily = TextFont, fontWeight = FontWeight.SemiBold, fontSize = (line * 0.85f).asText(), softWrap = false,
            modifier = Modifier.background(fill, androidx.compose.foundation.shape.RoundedCornerShape(line * 0.25f))
                .padding(horizontal = line * 0.35f, vertical = line * 0.1f),
        )
    }

    /** The US index's bands: good, moderate, unhealthy for some, unhealthy, very unhealthy, hazardous. */
    internal fun airColours(aqi: Int): Pair<Color, Color> = when {
        aqi <= 50 -> Color(0xFF8BB33A) to Color.White
        aqi <= 100 -> Color(0xFFF2C230) to Color(0xFF3A2E00)
        aqi <= 150 -> Color(0xFFF08A24) to Color.White
        aqi <= 200 -> Color(0xFFD9403A) to Color.White
        aqi <= 300 -> Color(0xFF8E4A9E) to Color.White
        else -> Color(0xFF7A2232) to Color.White
    }

    internal fun ordinal(day: Int) = when {
        day in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }

    private fun shade(y: Float): Brush {
        val dark = Color.Black.copy(alpha = 0.6f)
        return when {
            y < 0.34f -> Brush.verticalGradient(0f to dark, 0.6f to Color.Transparent)
            y < 0.67f -> Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.3f)))
            else -> Brush.verticalGradient(0.4f to Color.Transparent, 1f to dark)
        }
    }

    private suspend fun load(context: Context, uri: String, width: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
                decoder.setTargetSampleSize(maxOf(1, info.size.width / width))
            }.asImageBitmap()
        } catch (e: Exception) {
            // The file was deleted, or it isn't a picture. Fall back to the drawn scene.
            Log.w("Nook", "Could not load photo", e)
            null
        }
    }
}
