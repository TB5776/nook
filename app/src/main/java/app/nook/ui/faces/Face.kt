package app.nook.ui.faces

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.nook.data.ClockLook
import app.nook.data.Weather
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything a clock face may draw. [now] only changes once a minute. */
/** Set by the clock customiser: when present, the photo face lets the clock be dragged, and reports where it was let go,
 * as fractions of the room it has across and down. */
val LocalClockMover = androidx.compose.runtime.staticCompositionLocalOf<((Float, Float) -> Unit)?> { null }

data class FaceData(
    val now: LocalDateTime,
    val weather: Weather?,
    val city: String,
    /** Content URIs of the user's own pictures. */
    val photos: List<String>,
    val look: ClockLook = ClockLook(),
    /** Whether the app is in dark mode. */
    val dark: Boolean = true,
    /** True in the face picker, where several faces are drawn small at once. */
    val preview: Boolean = false,
    /** When the next alarm goes off, if that's within a day. */
    val nextAlarm: LocalDateTime? = null,
)

/**
 * A clock face. To add one, implement this and list it in [Faces]. Draw edge to edge, and size everything
 * from the space you're given, since the picker shows the same composable in miniature.
 */
interface Face {
    /** Saved in settings, so never change it. */
    val id: String
    val name: String
    @Composable fun Draw(data: FaceData, modifier: Modifier)
}

object Faces {
    val all: List<Face> = listOf(PhotoFace, StandbyFace, WeatherFace, DigitsFace, BubbleFace)
    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all.first()
}

/** "12:20", in whichever format the user picked. */
internal val FaceData.time get() = now.show(if (look.twentyFourHour) "H:mm" else "h:mm")

internal fun shortTime(at: Long, twentyFourHour: Boolean): String =
    LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), java.time.ZoneId.systemDefault())
        .let { it.show(if (twentyFourHour) "EEE H:mm" else "EEE h:mm") + if (twentyFourHour) "" else if (it.hour < 12) "am" else "pm" }

internal fun LocalDateTime.show(pattern: String): String = format(DateTimeFormatter.ofPattern(pattern, Locale.UK))
