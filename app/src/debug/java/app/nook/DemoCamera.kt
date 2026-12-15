package app.nook

import app.nook.home.Video
import app.nook.home.describe
import app.nook.home.settle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.*
import kotlin.concurrent.thread
import kotlin.math.abs

/** Stands in for a Nest camera: takes an offer and sends back real live video, of a ball crossing a yard. */
class DemoCamera(app: NookApp) {
    private val factory = Video.factory(app)
    private var connection: PeerConnection? = null
    @Volatile private var running = false

    suspend fun answer(offer: String): String? {
        check(Regex("m=(\\w+)").findAll(offer).map { it.groupValues[1] }.toList() == listOf("audio", "video", "application")) { "Nest would refuse this offer" }
        val gathered = CompletableDeferred<Unit>()
        val c = factory.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()), object : PeerConnection.Observer {
            override fun onIceGatheringChange(now: PeerConnection.IceGatheringState) { if (now == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit) }
            override fun onSignalingChange(now: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(now: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceCandidate(candidate: IceCandidate) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
        })!!
        connection = c
        val source = factory.createVideoSource(false)
        c.settle { setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        c.addTrack(factory.createVideoTrack("demo", source))
        val answer = c.describe { createAnswer(it, MediaConstraints()) } ?: return null
        c.settle { setLocalDescription(it, answer) }
        withTimeoutOrNull(2_000) { gathered.await() }
        film(source)
        return c.localDescription.description
    }

    private fun film(source: VideoSource) {
        running = true
        thread(name = "demo-camera") {
            var n = 0
            while (running) {
                val (w, h) = 960 to 1280
                val buffer = JavaI420Buffer.allocate(w, h)
                val x = 480 + 380 * kotlin.math.sin(n / 15.0); val y = 900.0
                for (row in 0 until h) for (col in 0 until w) {
                    val ball = (col - x) * (col - x) + (row - y) * (row - y) < 90 * 90
                    buffer.dataY.put(row * buffer.strideY + col, (if (ball) 235 else if (row < 560) 190 - row / 8 else if (abs(col - 480) < (row - 500) / 2) 130 else 90).toByte())
                }
                for (row in 0 until h / 2) for (col in 0 until w / 2) {
                    val path = abs(col * 2 - 480) < (row * 2 - 500) / 2
                    buffer.dataU.put(row * buffer.strideU + col, (if (row < 280) 150 else if (path) 125 else 100).toByte())
                    buffer.dataV.put(row * buffer.strideV + col, (if (row < 280) 110 else if (path) 135 else 110).toByte())
                }
                val frame = VideoFrame(buffer, 0, System.nanoTime())
                source.capturerObserver.onFrameCaptured(frame)
                frame.release()
                n++
                Thread.sleep(60)
            }
        }
    }

    fun stop() { running = false; connection?.close(); connection = null }
}
