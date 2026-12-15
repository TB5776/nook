package app.nook

import app.nook.brain.Gemini
import app.nook.brain.Phrases
import app.nook.data.*
import app.nook.voice.SpeechPipeline
import app.nook.ui.focusOf
import org.junit.Assert.*
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime

class BrainTest {
    @Test fun explainsGeminiFailures() {
        assertTrue("allowance" in Gemini.failure(429, ""))
        assertTrue("key" in Gemini.failure(400, "API key not valid. Please pass a valid API key."))
        assertTrue("trouble" in Gemini.failure(503, ""))
    }

    @Test fun phrasesLengthsAndTimes() {
        assertEquals("1 hour and 30 minutes", Phrases.length(Duration.ofMinutes(90)))
        assertEquals("1 minute and 1 second", Phrases.length(Duration.ofSeconds(61)))
        val now = LocalDateTime.of(2026, 12, 12, 15, 0)
        assertEquals("at 7:05 PM", Phrases.whenever(now.withHour(19).withMinute(5), now))
        assertEquals("tomorrow at 9 AM", Phrases.whenever(now.plusDays(1).withHour(9), now))
        assertEquals("call your mum", Phrases.flipPerson("call my mum"))
    }

    @Test fun matchesMisheardAppNames() {
        val apps = listOf("Spotify", "YouTube", "YouTube Music", "Settings")
        assertEquals(1, Apps.match("you tube", apps))
        assertEquals(2, Apps.match("youtube music", apps))
        assertEquals(0, Apps.match("spotty fi", apps))
        assertNull(Apps.match("netflix", apps))
    }

    @Test fun scheduleSurvivesSaving() {
        val items = listOf(Item(1, Item.Kind.TIMER, "pasta", 100, 50), Item(2, Item.Kind.REMINDER, "call \"mum\"", 200, 0, true),
            Item(3, Item.Kind.TIMER, "", 300, 90, pausedLeft = 40))
        assertEquals(items, Schedule.parse(Schedule.write(items)))
    }

    @Test fun pausedTimersKeepTheirTime() {
        val running = Item(1, Item.Kind.TIMER, "pasta", dueAt = 10_000, length = 10_000)
        val paused = running.paused(true, now = 4_000)
        assertEquals(6_000, paused.left(now = 99_000))
        assertEquals(paused, paused.paused(true, now = 50_000))
        val again = paused.paused(false, now = 100_000)
        assertEquals(running.copy(dueAt = 106_000), again)
        assertEquals(running.copy(ringing = true), running.copy(ringing = true).paused(true, now = 11_000))
    }

    @Test fun showsTheRightTimer() {
        val a = Item(1, Item.Kind.TIMER, "a", 10, 10, pausedLeft = 5); val b = Item(2, Item.Kind.TIMER, "b", 20, 20); val c = Item(3, Item.Kind.TIMER, "c", 30, 30)
        assertEquals(c, focusOf(listOf(a, b, c), 3))
        assertEquals(b, focusOf(listOf(a, b, c), 9))
        assertEquals(2L, focusOf(listOf(a, b.copy(ringing = true), c), 3)?.id)
        assertNull(focusOf(emptyList(), 1))
    }

    @Test fun stripsWakeWordAndNoise() {
        assertEquals("what time is it", SpeechPipeline.clean("hey nook what time is it"))
        assertEquals("", SpeechPipeline.clean("Um."))
        assertEquals("What time is it?", SpeechPipeline.clean("Hey Nook, What time is it?"))
        assertEquals("", SpeechPipeline.clean("hey nook"))
    }
}
