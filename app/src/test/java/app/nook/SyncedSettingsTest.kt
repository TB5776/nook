package app.nook

import app.nook.data.ClockLook
import app.nook.data.ClockPlace
import app.nook.data.ClockSize
import app.nook.data.NightWhen
import app.nook.data.Preferences
import app.nook.data.ThemeChoice
import app.nook.data.synced
import app.nook.data.withSynced
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class SyncedSettingsTest {
    private val mine = Preferences(
        geminiKey = "secret", room = "Kitchen", city = "Leeds", theme = ThemeChoice.DARK, face = "digits",
        clock = ClockLook(ClockSize.LARGE, ClockPlace.CENTRE, twentyFourHour = true, showWeather = false, showDate = true, x = 0.25f, y = 0.75f),
        uiScale = 1.15f, night = NightWhen.SUNSET, nightFrom = LocalTime.of(23, 30), nightTo = LocalTime.of(6, 45), nightBrightness = 0.2f,
        snoozeMinutes = 5, sunriseMinutes = 30, followUpSeconds = 0, autoUpdate = false,
    )

    @Test fun secretsNeverLeave() {
        val sent = mine.synced().toString()
        assertFalse(sent.contains("secret"))
        assertFalse(sent.contains("gemini", ignoreCase = true))
    }

    @Test fun everythingComesBackTheSame() {
        val (back, taken) = Preferences().withSynced(JSONObject(mine.synced().toString()))
        // The town is looked up rather than copied, and the key stays where it was.
        assertEquals(mine.copy(city = "", geminiKey = ""), back)
        assertFalse("city" in taken)
    }

    @Test fun nonsenseIsIgnored() {
        val wild = JSONObject("""{"theme":"PURPLE","face":"clippy","uiScale":5,"snoozeMinutes":2.5,"nightFrom":"25:00","clockX":0.5,"autoUpdate":"yes"}""")
        val (back, taken) = mine.withSynced(wild)
        assertEquals(mine, back)
        assertTrue(taken.isEmpty())
    }

    @Test fun choosingAPlaceClearsTheDraggedPosition() {
        val (back, taken) = mine.withSynced(JSONObject("""{"clockPlace":"TOP_LEFT","clockX":null,"clockY":null}"""))
        assertEquals(ClockPlace.TOP_LEFT, back.clock.place)
        assertEquals(null, back.clock.x)
        assertEquals(listOf("clockPlace", "clockX", "clockY"), taken)
    }
}
