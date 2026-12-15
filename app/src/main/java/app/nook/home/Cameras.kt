package app.nook.home

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import app.nook.NookApp
import app.nook.Phase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

/** What's being watched, for the screen to draw. */
data class Watching(
    val camera: Device,
    val live: Boolean = false,
    /** Set once it has gone wrong. Shown as it is. */
    val problem: String? = null,
    /** Opened by somebody at the door, not by anybody in here. */
    val rang: Boolean = false,
    val talking: Boolean = false,
    /** Whether it can play our voice. */
    val talks: Boolean = false,
    /** Width over height. */
    val shape: Float = 16f / 9,
)

/** Live video from cameras and doorbells, one at a time. Main thread only. */
class Cameras(private val app: NookApp, private val scope: CoroutineScope) {
    private val state = MutableStateFlow<Watching?>(null)
    val watching: StateFlow<Watching?> = state
    private var job: Job? = null
    private var stream: Stream? = null

    /** Where the picture goes. */
    @Volatile var screen: VideoSink? = null

    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(Video.sound).build()

    private val lastRang = mutableMapOf<String, Long>()
    /** Doorbells, as they're pressed. Google can report one press more than once. */
    val rings: Flow<Device> = app.home.rings.mapNotNull { id ->
        val now = System.currentTimeMillis()
        if (now - (lastRang.put(id, now) ?: 0) < REPEAT_MS) null else app.home.devices.firstOrNull { it.id == id }
    }

    init {
        scope.launch {
            // Nobody's looking once another app is in front, and a battery camera shouldn't run for nothing.
            var front = false
            app.homeVisible.collect { if (front && !it) close(); front = it }
        }
        // Quiet while talking to Nook, so it hears the right person.
        scope.launch { app.conversation.collect { stream?.sound(it.phase == Phase.IDLE) } }
        // Muting the microphone mutes it for everybody.
        scope.launch { app.settings.values.collect { if (it.micMuted && state.value?.talking == true) talk(false) } }
    }

    fun open(camera: Device, rang: Boolean = false) {
        if (state.value?.let { it.camera.id == camera.id && it.problem == null } == true) return
        val before = job
        job?.cancel()
        state.value = Watching(camera, rang = rang, talks = app.home.source.talks(camera.id))
        audio.requestAudioFocus(focus)
        job = scope.launch {
            before?.cancelAndJoin()
            val link = app.home.source
            var live: HomeLink.Live? = null
            val stream = withContext(Dispatchers.Default) { Stream(app) { screen?.onFrame(it) } }
            this@Cameras.stream = stream
            try {
                launch { stream.shape.collect { shape -> if (shape != null) change { it.copy(live = true, shape = shape) } } }
                val offer = stream.offer(link.talks(camera.id)) ?: return@launch fail(camera)
                val answer = withTimeoutOrNull(ANSWER_MS) { link.watch(camera.id, offer) } ?: return@launch fail(camera)
                live = answer
                stream.session = answer.session
                stream.sound(app.conversation.value.phase == Phase.IDLE)
                if (!stream.accept(answer.answer) || withTimeoutOrNull(PICTURE_MS) { stream.started.await() } != true) return@launch fail(camera)
                val until = System.currentTimeMillis() + if (rang) RING_MS else WATCH_MS
                var left = answer.seconds
                while (System.currentTimeMillis() < until) {
                    // Asked for a little early, so there's no gap.
                    val wait = (left - 20).coerceAtLeast(5) * 1_000L
                    if (withTimeoutOrNull(minOf(wait, until - System.currentTimeMillis())) { stream.ended.await() } != null) return@launch fail(camera, "lost")
                    if (System.currentTimeMillis() < until) left = link.watchLonger(camera.id, answer.session) ?: return@launch fail(camera, "lost")
                }
                close()
            } finally {
                this@Cameras.stream = null
                withContext(NonCancellable) {
                    live?.let { withTimeoutOrNull(5_000) { link.stopWatching(camera.id, it.session) } }
                    withContext(Dispatchers.Default) { stream.release() }
                }
            }
        }
        job?.invokeOnCompletion { if (state.value == null) audio.abandonAudioFocusRequest(focus) }
    }

    private fun change(with: (Watching) -> Watching) = state.update { it?.let(with) }

    private fun fail(camera: Device, why: String = "") {
        Log.w("Nook", "No picture from a ${camera.kind.name.lowercase()} $why")
        change { it.copy(live = false, talking = false, problem = if (why == "lost") "The picture stopped." else "${camera.name} isn’t sending a picture.") }
    }

    fun close() {
        state.value = null
        job?.cancel()
        audio.abandonAudioFocusRequest(focus)
    }

    /** Lets whoever is at the camera hear this room. */
    fun talk(on: Boolean) {
        val stream = stream ?: return
        val camera = state.value?.takeIf { it.live }?.camera ?: return
        if (on && app.settings.values.value.micMuted) return
        scope.launch {
            val session = stream.session ?: return@launch
            // Off here first, so nothing's heard after "Stop talking" even if the camera doesn't answer.
            if (!on) { stream.talk(false); change { it.copy(talking = false) } }
            if (!app.home.source.talk(camera.id, session, on) || !on || this@Cameras.stream !== stream) return@launch
            stream.talk(true)
            change { it.copy(talking = on) }
        }
    }

    private companion object {
        const val REPEAT_MS = 15_000L
        const val ANSWER_MS = 20_000L
        /** A battery camera takes a while to wake up. */
        const val PICTURE_MS = 20_000L
        const val WATCH_MS = 10 * 60_000L
        const val RING_MS = 2 * 60_000L
    }
}

/** What every stream shares. */
internal object Video {
    val sound: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    val egl: EglBase by lazy { EglBase.create() }
    private var made: PeerConnectionFactory? = null

    @Synchronized fun factory(context: Context): PeerConnectionFactory = made ?: run {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        val device = JavaAudioDeviceModule.builder(context.applicationContext).setAudioAttributes(sound).createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(device)
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, false))
            .createPeerConnectionFactory().also { made = it }
    }
}

/** One connection to one camera. */
private class Stream(context: Context, onFrame: (VideoFrame) -> Unit) {
    private val factory = Video.factory(context)
    /** Null until there's a picture. */
    val shape = MutableStateFlow<Float?>(null)
    val started = CompletableDeferred<Boolean>()
    val ended = CompletableDeferred<Unit>()
    @Volatile var session: String? = null
    private val gathered = CompletableDeferred<Unit>()
    private var heard: AudioTrack? = null
    @Volatile private var audible = true
    private var mic: Pair<AudioSource, AudioTrack>? = null

    private val sink = VideoSink { frame ->
        shape.value = frame.rotatedWidth.toFloat() / frame.rotatedHeight
        started.complete(true)
        onFrame(frame)
    }

    private val connection = factory.createPeerConnection(
        PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN },
        object : PeerConnection.Observer {
            override fun onIceGatheringChange(now: PeerConnection.IceGatheringState) { if (now == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit) }
            override fun onConnectionChange(now: PeerConnection.PeerConnectionState) {
                if (now == PeerConnection.PeerConnectionState.FAILED || now == PeerConnection.PeerConnectionState.CLOSED) { started.complete(false); ended.complete(Unit) }
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                when (val track = transceiver.receiver.track()) {
                    is VideoTrack -> track.addSink(sink)
                    is AudioTrack -> { heard = track; track.setEnabled(audible) }
                }
            }
            override fun onSignalingChange(now: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(now: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceCandidate(candidate: IceCandidate) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
        })

    /** Nest cameras insist on sound, then picture, then data, in that order. */
    suspend fun offer(talks: Boolean): String? {
        val c = connection ?: return null
        // Otherwise it opens the microphone as soon as it connects, whether or not anybody is talking.
        c.setAudioRecording(false)
        c.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, RtpTransceiver.RtpTransceiverInit(if (talks) RtpTransceiver.RtpTransceiverDirection.SEND_RECV else RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        c.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        c.createDataChannel("data", DataChannel.Init())
        val offer = c.describe { createOffer(it, MediaConstraints()) } ?: return null
        if (!c.settle { setLocalDescription(it, offer) }) return null
        // There's only one chance to say how we can be reached.
        withTimeoutOrNull(2_000) { gathered.await() }
        return c.localDescription?.description
    }

    suspend fun accept(answer: String) = connection?.settle { setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) } == true

    fun sound(on: Boolean) { audible = on; heard?.setEnabled(on) }

    fun talk(on: Boolean) {
        val sender = connection?.transceivers?.firstOrNull { it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO }?.sender ?: return
        // The microphone is only opened for this once somebody wants to talk.
        val track = if (on) (mic ?: factory.createAudioSource(MediaConstraints()).let { it to factory.createAudioTrack("mic", it) }.also { mic = it }).second else null
        sender.setTrack(track, false)
        connection.setAudioRecording(on)
    }

    fun release() {
        connection?.dispose()
        mic?.let { (source, track) -> track.dispose(); source.dispose() }
        started.complete(false)
        ended.complete(Unit)
    }
}

internal suspend fun PeerConnection.describe(ask: PeerConnection.(SdpObserver) -> Unit): SessionDescription? {
    val result = CompletableDeferred<SessionDescription?>()
    ask(object : SdpObserver {
        override fun onCreateSuccess(made: SessionDescription) { result.complete(made) }
        override fun onCreateFailure(why: String?) { Log.w("Nook", "Video: $why"); result.complete(null) }
        override fun onSetSuccess() = Unit
        override fun onSetFailure(why: String?) = Unit
    })
    return result.await()
}

/** Returns false if it was refused. */
internal suspend fun PeerConnection.settle(ask: PeerConnection.(SdpObserver) -> Unit): Boolean {
    val result = CompletableDeferred<Boolean>()
    ask(object : SdpObserver {
        override fun onSetSuccess() { result.complete(true) }
        override fun onSetFailure(why: String?) { Log.w("Nook", "Video: $why"); result.complete(false) }
        override fun onCreateSuccess(made: SessionDescription) = Unit
        override fun onCreateFailure(why: String?) = Unit
    })
    return result.await()
}
