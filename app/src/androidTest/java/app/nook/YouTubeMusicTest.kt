package app.nook

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.media.session.MediaSessionManager
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.nook.music.MusicApps
import app.nook.music.MusicDirector
import app.nook.music.MusicListener
import app.nook.music.MusicRequest
import app.nook.music.PlayPresser
import app.nook.music.TopResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Plays real music, so it needs YouTube Music signed in. Skipped where it isn't installed. */
@RunWith(AndroidJUnit4::class)
class YouTubeMusicTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val director by lazy { MusicDirector(context.applicationContext as NookApp) }

    private fun session() = context.getSystemService(MediaSessionManager::class.java).getActiveSessions(MusicListener.name(context)).firstOrNull { it.packageName == TopResult.APP }

    /** Asks as if it had been spoken, from the home screen, and reports what's on once Nook is back in front. */
    private fun playing(request: MusicRequest): String {
        val app = context.applicationContext as NookApp
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(3_000)
        val start = SystemClock.elapsedRealtime()
        val reply = runBlocking(Dispatchers.Main) { director.play(request, "youtube music") }
        Thread.sleep(1_500)
        while (!app.homeVisible.value && SystemClock.elapsedRealtime() - start < 30_000) Thread.sleep(100)
        val took = SystemClock.elapsedRealtime() - start
        assertTrue("never came back", app.homeVisible.value)
        Thread.sleep(6_000) // Still going with YouTube Music out of sight?
        val c = session()!!
        val d = c.metadata!!.description
        return "${d.title} / ${d.subtitle} state=${c.playbackState?.state} queue=${c.queue?.size}".also { Log.i("NookTest", "${request.query} -> $it after ${took}ms, said '$reply'") }
    }

    @Test fun playsWhatWasAskedFor() {
        // What the real service asks for in play_presser.xml.
        ins.uiAutomation.serviceInfo = ins.uiAutomation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        PlayPresser.screen = { ins.uiAutomation.rootInActiveWindow }
        assumeTrue(MusicApps.installed(context).any { it.packageName == TopResult.APP })
        assertTrue("Weeknd" in playing(MusicRequest("blinding lights", "the weeknd")))
        assertTrue("state=3" in playing(MusicRequest(query = "michael jackson")))
        assertTrue("Adele" in playing(MusicRequest(artist = "adele")))
        assertTrue("state=3" in playing(MusicRequest(query = "jazz")))
        assertTrue("Queen" in playing(MusicRequest(query = "bohemian rhapsody")))
    }
}
