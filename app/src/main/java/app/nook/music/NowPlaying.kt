package app.nook.music

import android.graphics.Bitmap
import android.os.SystemClock

data class QueuedTrack(
    val id: Long, val title: String, val artist: String, val album: String = "",
    /** Its artwork, or where to find it. */
    val art: Bitmap? = null, val artAddress: String? = null,
) {
    val byline get() = byline(artist, album)
}

/** "Tyler, The Creator — IGOR". */
private fun byline(artist: String, album: String) = listOf(artist, album).filter { it.isNotEmpty() }.distinct().joinToString(" — ")

/** What's playing, whether it's in another app or Nook's own radio. */
data class NowPlaying(
    /** Null for the radio. */
    val packageName: String?,
    val source: String,
    val title: String,
    val artist: String = "",
    /** Empty when the app keeps it to itself. */
    val album: String = "",
    val art: Bitmap? = null,
    val playing: Boolean = false,
    /** The radio is still connecting. */
    val loading: Boolean = false,
    val live: Boolean = false,
    /** 0 when the app doesn't say. */
    val duration: Long = 0,
    val canSeek: Boolean = false,
    val canSkip: Boolean = true,
    /** What comes after this one. Empty when the app keeps it to itself. */
    val upNext: List<QueuedTrack> = emptyList(),
    /** The song on the radio, when the station says. */
    val onAir: String? = null,
    private val positionThen: Long = 0,
    private val then: Long = 0,
    private val speed: Float = 1f,
) {
    /** Apps only report the position now and then, so work out where it has got to since. */
    fun position(at: Long = SystemClock.elapsedRealtime()): Long {
        val moved = if (playing && then > 0) ((at - then) * speed).toLong() else 0
        val position = (positionThen + moved).coerceAtLeast(0)
        return if (duration > 0) position.coerceAtMost(duration) else position
    }

    /** "Bohemian Rhapsody by Queen". */
    fun describe() = if (onAir != null) "$title, playing $onAir" else if (isRadio || artist.isEmpty()) title else "$title by $artist"

    val byline get() = byline(artist, album)
    val isRadio get() = packageName == null
    /** Stays the same while one track plays, whatever else about it changes. */
    val track get() = "$packageName\n$title\n$artist"
}
