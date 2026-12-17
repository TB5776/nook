package app.nook.music

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.view.KeyEvent
import app.nook.NookApp
import app.nook.command.MediaAction
import app.nook.data.Web
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Follows and controls whatever is playing, in any app or on Nook's radio. Main thread only. */
class Player(private val app: NookApp) {
    private val sessions = app.getSystemService(MediaSessionManager::class.java)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val state = MutableStateFlow<NowPlaying?>(null)
    val now = state.asStateFlow()

    /** Debug builds only, from SayReceiver: shows a song as playing, so the player and lyrics can be tried out. */
    internal fun pretend(now: NowPlaying?) { state.value = now }
    val radio = Radio(app) { publish() }

    private val followed = mutableMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var current: MediaController? = null
    private var watching = false
    private var pausedSince = 0L
    private var forget: Job? = null
    /** Pictures by address, including ones that failed, so they aren't fetched on every update. */
    private val pictures = LruCache<String, Picture>(12)
    private val thumbnails = LruCache<String, Bitmap>(40)
    private class Picture(val bitmap: Bitmap?)

    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    /** Does nothing until the user gives access. Called again when they do. */
    fun watch() {
        if (watching || !MusicListener.allowed(app)) return
        try {
            sessions.addOnActiveSessionsChangedListener(changed, MusicListener.name(app))
            watching = true
            follow(sessions.getActiveSessions(MusicListener.name(app)))
        } catch (e: SecurityException) {
            Log.w("Nook", "Not allowed to see what's playing", e)
        }
    }

    fun unwatch() {
        if (!watching) return
        watching = false
        sessions.removeOnActiveSessionsChangedListener(changed)
        follow(emptyList())
    }

    private fun follow(active: List<MediaController>) {
        val others = active.filter { it.packageName != app.packageName }
        val tokens = others.map { it.sessionToken }.toSet()
        followed.keys.filter { it !in tokens }.forEach { token -> followed.remove(token)?.let { (c, callback) -> c.unregisterCallback(callback) } }
        others.filter { it.sessionToken !in followed }.forEach { controller ->
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(s: PlaybackState?) = publish()
                override fun onMetadataChanged(m: MediaMetadata?) = publish()
                override fun onQueueChanged(q: MutableList<MediaSession.QueueItem>?) = publish()
                override fun onSessionDestroyed() { followed.remove(controller.sessionToken); publish() }
            }
            controller.registerCallback(callback)
            followed[controller.sessionToken] = controller to callback
        }
        publish()
    }

    /** The one that's playing, or failing that the one that last was. */
    private fun choose(): MediaController? {
        val all = followed.values.map { it.first }.filter { it.title().isNotEmpty() }
        return all.firstOrNull { it.isPlaying() } ?: all.firstOrNull { it.sessionToken == current?.sessionToken } ?: all.firstOrNull()
    }

    private fun publish() {
        val onAir = radio.nowPlaying(radio.station?.art?.let(::picture))
        current = choose()
        val next = if (onAir != null && !(current?.isPlaying() == true && !onAir.playing && !onAir.loading)) onAir else current?.let(::describe)
        // Something paused a while ago is no longer what's playing.
        if (next == null || next.playing || next.loading) pausedSince = 0
        else if (pausedSince == 0L || next.track != state.value?.track) pausedSince = SystemClock.elapsedRealtime()
        val stale = pausedSince > 0 && SystemClock.elapsedRealtime() - pausedSince >= FORGET_AFTER_MS
        state.value = next.takeUnless { stale }
        forget?.cancel()
        if (pausedSince > 0 && !stale) forget = app.scope.launch { delay(FORGET_AFTER_MS); publish() }
    }

    private fun describe(c: MediaController): NowPlaying {
        val m = c.metadata
        val s = c.playbackState
        val actions = s?.actions ?: 0
        val queue = c.queue.orEmpty()
        val at = queue.indexOfFirst { it.queueId == s?.activeQueueItemId }
        return NowPlaying(
            packageName = c.packageName,
            source = label(c.packageName),
            title = c.title(),
            artist = m?.text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
            album = m?.text(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                ?: m?.text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)?.let(::picture),
            playing = c.isPlaying(),
            duration = m?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            canSkip = actions and (PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            // Without knowing which is playing there's no telling what's next.
            upNext = if (at < 0) emptyList() else queue.drop(at + 1).take(30).map {
                QueuedTrack(it.queueId, it.description.title?.toString().orEmpty(), it.description.subtitle?.toString().orEmpty(),
                    it.description.extras?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(), it.description.iconBitmap, it.description.iconUri?.toString())
            }.filter { it.title.isNotEmpty() },
            positionThen = s?.position ?: 0,
            then = s?.lastPositionUpdateTime ?: 0,
            speed = s?.playbackSpeed ?: 1f,
        )
    }

    private fun MediaController.isPlaying() = playbackState?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)
    private fun MediaController.title() = metadata?.text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty()
    private fun MediaMetadata.text(vararg keys: String) = keys.firstNotNullOfOrNull { getText(it)?.toString()?.trim()?.ifEmpty { null } }

    private fun label(packageName: String) = try {
        app.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) { "Music" }

    /** Returns straight away, and updates again once a new picture has arrived. */
    private fun picture(address: String): Bitmap? {
        pictures.get(address)?.let { return it.bitmap }
        pictures.put(address, Picture(null))
        app.scope.launch {
            val bitmap = fetch(address, 600)
            if (bitmap != null) { pictures.put(address, Picture(bitmap)); publish() }
        }
        return null
    }

    /** A small picture for the list of what's next. */
    suspend fun thumbnail(address: String): Bitmap? =
        thumbnails.get(address) ?: fetch(address, 120)?.also { thumbnails.put(address, it) }

    private suspend fun fetch(address: String, size: Int): Bitmap? = try {
        val uri = Uri.parse(address)
        val bytes = if (uri.scheme == "http" || uri.scheme == "https") Web.bytes(address, 5_000_000)
            else withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
        withContext(Dispatchers.Default) { bytes?.let { decode(it, size) } }
    } catch (e: IOException) { null } catch (e: SecurityException) { null }

    private fun decode(bytes: ByteArray, smallest: Int): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(size.outWidth, size.outHeight) / smallest) })
    }

    // --- Controls ---

    /** Returns something to say if it can't, or "". */
    fun control(action: MediaAction): String {
        val playing = state.value
        if (action == MediaAction.PAUSE && playing?.playing != true && playing?.loading != true && !audio.isMusicActive) return "Nothing is playing."
        if (playing?.isRadio == true) return when (action) {
            MediaAction.PLAY -> { radio.resume(); "" }
            MediaAction.PAUSE -> { radio.pause(); "" }
            MediaAction.NEXT, MediaAction.PREVIOUS -> "This is live radio, so there's nothing to skip. You can ask for another station."
        }
        val controls = current?.transportControls
        if (playing != null && controls != null) when (action) {
            MediaAction.PLAY -> controls.play()
            MediaAction.PAUSE -> controls.pause()
            MediaAction.NEXT -> controls.skipToNext()
            MediaAction.PREVIOUS -> controls.skipToPrevious()
        } else pressKey(action)
        return ""
    }

    /** Works on most players even without access to what's playing. */
    private fun pressKey(action: MediaAction) {
        val key = when (action) {
            MediaAction.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        val at = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_DOWN, key, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_UP, key, 0))
    }

    fun seek(to: Long) { current?.transportControls?.seekTo(to) }
    fun playQueued(id: Long) { current?.transportControls?.skipToQueueItem(id) }

    fun openSource() {
        val c = current ?: return
        app.opened = c.packageName
        try { c.sessionActivity?.send() ?: throw android.app.PendingIntent.CanceledException() }
        catch (_: android.app.PendingIntent.CanceledException) {
            app.packageManager.getLaunchIntentForPackage(c.packageName)?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** Asks an app that's already open to play something, without bringing it on screen. Returns whether it did. */
    suspend fun playQuietly(packageName: String, request: MusicRequest): Boolean {
        if (PlayPresser.needed(packageName)) return false // Says it can, then refuses.
        val controller = followed.values.map { it.first }.firstOrNull { it.packageName == packageName } ?: return false
        if ((controller.playbackState?.actions ?: 0) and PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) return false
        val before = controller.title()
        val wasPlaying = controller.isPlaying()
        controller.transportControls.playFromSearch(request.query, request.extras())
        // It may well pick the song that was already there, so starting to play counts too.
        return waitFor(SEARCH_WAIT_MS) { controller.isPlaying() && controller.title().let { it.isNotEmpty() && (it != before || !wasPlaying) } }
    }

    /** Notes what [packageName] is doing, for [startedSince] to compare with. */
    fun mark(packageName: String) = Mark(packageName, followed.values.map { it.first }.firstOrNull { it.packageName == packageName && it.isPlaying() }?.title(), SystemClock.elapsedRealtime())

    class Mark(val packageName: String, val title: String?, val at: Long)

    /** Whether something new, or the same song from the top, starts in the next few seconds. */
    suspend fun startedSince(mark: Mark): Boolean = waitFor(START_WAIT_MS) {
        followed.values.map { it.first }.any { c ->
            val s = c.playbackState
            c.packageName == mark.packageName && c.isPlaying() && c.title().isNotEmpty() &&
                (c.title() != mark.title || s != null && s.lastPositionUpdateTime > mark.at && s.position < 3_000)
        }
    }

    private suspend fun waitFor(limit: Long, check: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + limit
        while (SystemClock.elapsedRealtime() < end) { if (check()) return true; delay(150) }
        return false
    }

    private companion object {
        const val FORGET_AFTER_MS = 10 * 60_000L
        const val SEARCH_WAIT_MS = 8_000L
        const val START_WAIT_MS = 12_000L
    }
}
