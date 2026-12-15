package app.nook.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import app.nook.MainActivity
import app.nook.MicState
import app.nook.NookApp
import app.nook.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.android.StorageService

/** Keeps the assistant alive: owns the microphone, the voice and the once-a-second timer check. */
class NookService : Service() {
    inner class Local : Binder() {
        val assistant get() = this@NookService.assistant
        fun previewVoice() = speaker.speak("Hello, this is how I sound.") {}
        /** Call after the microphone permission changes. */
        fun refreshMicrophone() = this@NookService.refreshMicrophone()
    }

    private val app get() = application as NookApp
    private val scope: CoroutineScope = MainScope()
    private lateinit var speaker: Speaker
    private lateinit var ringer: Ringer
    private lateinit var assistant: Assistant
    private lateinit var wakeLock: PowerManager.WakeLock
    private var model: Model? = null
    private var microphone: Microphone? = null
    private var retries = 0
    private var dictation: Dictation? = null
    private lateinit var popup: Popup
    /** Asked to listen before the microphone was ready. */
    private var listenWhenReady = false

    override fun onCreate() {
        super.onCreate()
        goForeground()
        speaker = Speaker(this) { Voice.choose(app.settings.values.value.voice, GoogleVoice.installed(this)) }
        ringer = Ringer(this)
        assistant = Assistant(app, scope, speaker, ringer, ears)
        popup = Popup(this, app, assistant)
        current = Local()
        // The Echo Show is always on mains power, so stay awake for timers and the wake word.
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nook:listening")
        wakeLock.acquire()

        scope.launch {
            assistant.resumeRinging()
            while (true) {
                assistant.tick()
                delay(1_000 - System.currentTimeMillis() % 1_000)
            }
        }
        scope.launch { app.settings.values.map { it.voice }.distinctUntilChanged().collect { speaker.prepare() } }
        scope.launch { popup.run() }
        scope.launch { app.cameras.rings.collect(assistant::doorbell) }
        scope.launch {
            // Check for a new version on start, then every twelve hours. The quiet run only uses Wi-Fi.
            while (true) {
                if (app.settings.values.value.autoUpdate) runCatching { app.updater.update(auto = true) }
                delay(12 * 60 * 60 * 1000L)
            }
        }
        scope.launch {
            app.settings.values.map { it.micMuted }.distinctUntilChanged().collect { refreshMicrophone() }
        }
        StorageService.unpack(this, "model-en-gb", "model", { loaded ->
            model = loaded
            refreshMicrophone()
        }, { e ->
            Log.e("Nook", "Speech model failed to load", e)
            app.mic.value = MicState.Failed("The speech model could not be loaded")
        })
    }

    private fun refreshMicrophone() {
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val loaded = model
        val blocked = when {
            !granted -> MicState.NeedsPermission
            app.settings.values.value.micMuted -> MicState.Muted
            loaded == null -> app.mic.value as? MicState.Failed ?: MicState.Starting
            else -> null
        }
        if (blocked != null) {
            microphone?.stop()
            microphone = null
            app.mic.value = blocked
            return
        }
        if (microphone != null) return
        // Built on the microphone's thread, because loading the dictation model takes a while.
        microphone = Microphone({ SpeechPipeline(loaded!!, dictation ?: Dictation(this).also { dictation = it }, listener) }, { why -> scope.launch { microphoneFailed(why) } })
        app.mic.value = MicState.Listening
        if (listenWhenReady) {
            listenWhenReady = false
            assistant.listen()
        }
    }

    /** Another app may be holding the mic, so keep trying at a gentler pace. */
    private suspend fun microphoneFailed(why: String) {
        microphone = null
        app.mic.value = MicState.Failed(why)
        assistant.dismiss()
        delay(minOf(60_000L, 2_000L shl minOf(retries++, 5)))
        if (microphone == null) refreshMicrophone()
    }

    private val ears = object : Assistant.Ears {
        override fun listen(seconds: Int) = microphone?.also { it.listen(seconds) } != null
        override fun cancel() { microphone?.cancel() }
    }

    /** Arrives on the audio thread. */
    private val listener = object : SpeechPipeline.Listener {
        override fun onWake(byName: Boolean) { scope.launch { retries = 0; assistant.onWake(byName) } }
        override fun onPartial(text: String) { scope.launch { assistant.onPartial(text) } }
        override fun onCommand(text: String) { scope.launch { assistant.onCommand(text) } }
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.listening)).setContentIntent(open).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LISTEN) {
            if (microphone != null) assistant.listen() else listenWhenReady = true
        }
        return START_STICKY
    }
    override fun onBind(intent: Intent?): IBinder = Local()

    override fun onDestroy() {
        current = null
        popup.hide()
        microphone?.stop()
        dictation?.close()
        speaker.shutdown()
        ringer.stop()
        scope.cancel()
        model?.close()
        wakeLock.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "listening"
        private const val ACTION_LISTEN = "app.nook.LISTEN"

        /** The running service, for Android's assistant hooks, which live in the same process. */
        var current: Local? = null
            private set

        /** With [listen], starts listening as soon as it can, as if "Hey Nook" had been said. */
        fun start(context: Context, listen: Boolean = false) {
            context.startForegroundService(Intent(context, NookService::class.java).setAction(if (listen) ACTION_LISTEN else null))
        }
    }
}
