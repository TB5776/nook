package app.nook

import app.nook.data.Updater
import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    @Test fun `reads a well-formed manifest`() {
        val r = Updater.parse("""{"versionCode":7,"versionName":"0.3.0","sha256":"ABCD","notes":"Faster wake word"}""")
        assertNotNull(r)
        assertEquals(7L, r!!.versionCode)
        assertEquals("0.3.0", r.versionName)
        assertEquals("ABCD", r.sha256)
        assertEquals("Faster wake word", r.notes)
    }

    @Test fun `notes are optional`() {
        val r = Updater.parse("""{"versionCode":2,"versionName":"0.1.1","sha256":"ff"}""")
        assertNotNull(r)
        assertEquals("", r!!.notes)
    }

    @Test fun `a missing version or checksum is rejected, not guessed`() {
        assertNull(Updater.parse("""{"versionName":"0.1.0","sha256":"ff"}"""))
        assertNull(Updater.parse("""{"versionCode":2,"versionName":"0.1.0"}"""))
    }

    @Test fun `junk is rejected rather than crashing`() {
        assertNull(Updater.parse("not json at all"))
        assertNull(Updater.parse(""))
        assertNull(Updater.parse("""{"versionCode":"not a number","sha256":"ff"}"""))
    }

    @Test fun `checksums are lower-case hex of the bytes`() {
        // Known SHA-256 of the empty input.
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Updater.sha256(ByteArray(0)))
    }
}
