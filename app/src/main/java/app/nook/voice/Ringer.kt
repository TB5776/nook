package app.nook.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.media.AudioManager
import android.util.Log
import java.io.IOException

/** The looping sound for a finished timer or an alarm. */
class Ringer(private val context: Context) {
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    val isRinging get() = player != null || tone != null

    /** 0–1, on top of the device's own alarm volume. */
    var level = 1f
        set(value) {
            field = value
            player?.setVolume(value, value)
        }

    fun start() {
        if (isRinging) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getValidRingtoneUri(context)
        val mp = MediaPlayer()
        try {
            if (uri == null) throw IOException("No ringtone on this device")
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            mp.setDataSource(context, uri)
            mp.isLooping = true
            mp.prepare()
            mp.setVolume(level, level)
            mp.start()
            player = mp
        } catch (e: Exception) {
            // A silent timer is the worst outcome, so fall back to a built-in tone.
            Log.w("Nook", "Alarm sound unavailable, using a tone", e)
            mp.release()
            tone = ToneGenerator(AudioManager.STREAM_ALARM, 80).apply { startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD) }
        }
    }

    fun stop() {
        player?.release()
        player = null
        tone?.release()
        tone = null
    }
}
