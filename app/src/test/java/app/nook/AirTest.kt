package app.nook

import app.nook.data.WeatherSource
import app.nook.ui.faces.PhotoFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AirTest {
    @Test fun readsTheIndex() {
        assertEquals(28, WeatherSource.parseAqi("""{"current":{"time":"2026-12-15T13:00","us_aqi":27.6}}"""))
    }

    @Test fun missingIndexIsNull() {
        assertNull(WeatherSource.parseAqi("""{"current":{"time":"2026-12-15T13:00"}}"""))
        assertNull(WeatherSource.parseAqi("""{}"""))
    }

    @Test fun bandsChangeAtTheUsBoundaries() {
        assertEquals(PhotoFace.airColours(0), PhotoFace.airColours(50))
        assertNotEquals(PhotoFace.airColours(50), PhotoFace.airColours(51))
        assertNotEquals(PhotoFace.airColours(150), PhotoFace.airColours(151))
        assertEquals(PhotoFace.airColours(301), PhotoFace.airColours(500))
    }
}
