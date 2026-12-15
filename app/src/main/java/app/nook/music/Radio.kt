package app.nook.music

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.media3.common.Player as Media3Player

/** Plays live stations. Main thread only. [onChange] runs whenever [nowPlaying] would be different. */
class Radio(private val context: Context, private val onChange: () -> Unit) {
    private enum class State { OFF, CONNECTING, PLAYING, PAUSED }

    var station: Station? = null
        private set
    /** The song, if the station sends it. */
    private var onAir: String? = null
    private val state = MutableStateFlow(State.OFF)
    private var retries = 0
    private val player by lazy { build() }

    @OptIn(UnstableApi::class)
    private fun build(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory().setUserAgent("Nook smart display").setAllowCrossProtocolRedirects(true)
        val player = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(http)).setWakeMode(C.WAKE_MODE_NETWORK).build()
        // Goes quiet by itself while Nook listens or talks, and stops when another app starts playing.
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        player.addListener(object : Media3Player.Listener {
            override fun onPlaybackStateChanged(now: Int) {
                // Live streams only end when the connection drops.
                if (now == Media3Player.STATE_ENDED) reconnect()
                if (now == Media3Player.STATE_READY && state.value == State.CONNECTING) { retries = 0; change(State.PLAYING) }
            }
            override fun onPlayerError(error: PlaybackException) {
                Log.w("Nook", "Radio: ${error.errorCodeName} ${error.cause?.message}")
                if (state.value == State.PLAYING) reconnect() else if (state.value == State.CONNECTING) stop()
            }
            override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
                if (!play && reason == Media3Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) pause()
            }
            override fun onMediaMetadataChanged(data: MediaMetadata) {
                // The station's own name often comes through here too.
                onAir = data.title?.toString()?.trim()?.takeIf { it.length > 3 && !it.equals(station?.name, ignoreCase = true) && !it.startsWith("http") }
                onChange()
            }
        })
        return player
    }

    private fun change(to: State) { state.value = to; onChange() }

    fun nowPlaying(art: Bitmap?): NowPlaying? = station?.takeIf { state.value != State.OFF }?.let {
        NowPlaying(null, "Radio", it.name, onAir ?: it.about, art = art, playing = state.value == State.PLAYING, loading = state.value == State.CONNECTING,
            live = true, canSkip = false, onAir = onAir)
    }

    /** Returns false if the station can't be played. */
    suspend fun play(wanted: Station): Boolean {
        station = wanted
        connect(wanted)
        val settled = withTimeoutOrNull(CONNECT_MS) { state.first { it != State.CONNECTING } }
        // Something else may have been asked for meanwhile.
        if (station != wanted) return false
        if (settled == null) stop()
        return settled == State.PLAYING
    }

    private fun connect(to: Station) {
        onAir = null
        change(State.CONNECTING)
        player.setMediaItem(MediaItem.fromUri(to.url))
        player.prepare()
        player.play()
    }

    private fun reconnect() {
        val again = station
        if (again == null || ++retries > 3) stop() else connect(again)
    }

    /** A paused live stream falls behind, so this hangs up and [resume] reconnects. */
    fun pause() {
        if (state.value != State.PLAYING && state.value != State.CONNECTING) return
        state.value = State.PAUSED
        player.playWhenReady = false
        player.stop()
        onAir = null
        onChange()
    }

    fun resume() {
        if (state.value == State.PAUSED) station?.let(::connect)
    }

    fun stop() {
        if (state.value == State.OFF) return
        state.value = State.OFF
        player.stop()
        player.clearMediaItems()
        onChange()
    }

    private companion object { const val CONNECT_MS = 10_000L }
}
