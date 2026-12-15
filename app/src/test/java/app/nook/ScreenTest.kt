package app.nook

import app.nook.data.Item
import app.nook.music.NowPlaying
import app.nook.ui.faces.PhotoFace
import app.nook.ui.segments
import app.nook.ui.toLevel
import app.nook.ui.toSlider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTest {
    @Test fun datesEndProperly() {
        val expected = mapOf(1 to "st", 2 to "nd", 3 to "rd", 4 to "th", 11 to "th", 12 to "th", 13 to "th", 21 to "st", 22 to "nd", 23 to "rd", 30 to "th", 31 to "st")
        expected.forEach { (day, ending) -> assertEquals("$day", ending, PhotoFace.ordinal(day)) }
    }

    @Test fun brightnessNeverGoesFullyDark() {
        assertTrue(toLevel(0f) > 0f)
        assertEquals(1f, toLevel(1f), 0f)
        assertEquals(0.6f, toSlider(toLevel(0.6f)), 0.001f)
    }

    @Test fun islandKeepsToWhatFits() {
        val timers = (1L..5).map { Item(it, Item.Kind.TIMER, "", it, 1) }
        val reminder = Item(9, Item.Kind.REMINDER, "call mum", 1)
        val song = NowPlaying("app", "Music", "Song")
        assertEquals(listOf("item 1", "item 2", "item 3", "more"), segments(timers, null, null).map { it.key })
        assertEquals(listOf("notice", "music", "item 1", "item 2", "more"), segments(timers, song, MicState.Muted).map { it.key })
        // Reminders wait their turn until they go off.
        assertTrue(segments(listOf(reminder), null, MicState.Listening).isEmpty())
        assertEquals(1, segments(listOf(reminder.copy(ringing = true)), null, null).size)
    }
}
