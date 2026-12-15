package app.nook.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.nook.R
import app.nook.home.Cameras
import app.nook.home.Video
import app.nook.home.Watching
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A camera filling the screen. The buttons fade away once the picture has been up for a while, and a tap brings them back. */
@Composable
fun CameraScreen(now: Watching, cameras: Cameras, muted: Boolean) = NookTheme(dark = true) {
    var touched by remember { mutableIntStateOf(0) }
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(touched, now.live, now.talking) {
        controls = true
        // Never hidden while the other end can hear.
        if (now.live && !now.talking) { delay(5_000); controls = false }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(null, null, onClickLabel = "Show the controls") { touched++ }, Alignment.Center) {
        if (now.problem == null) AndroidView({ VideoView(it).also { v -> cameras.screen = v } }, Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = now.shape < 1.6f),
            onRelease = { if (cameras.screen === it) cameras.screen = null; it.release() })
        if (!now.live) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
            if (now.problem == null) CircularProgressIndicator(Modifier.size(56.dp))
            Text(now.problem ?: "Connecting to ${now.camera.name}", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            if (now.problem != null) Button({ cameras.open(now.camera) }, Modifier.height(64.dp)) { Text("Try again", fontSize = 20.sp) }
        }
        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))).padding(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 40.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    IconButton(cameras::close, Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_back), "Close", Modifier.size(30.dp)) }
                    Column(Modifier.weight(1f)) {
                        PanelTitle(now.camera.name)
                        if (now.rang) Text("Someone rang the bell", fontSize = 20.sp)
                    }
                    if (now.live) Row(Modifier.padding(end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(0xFFFF453A), CircleShape))
                        Text("Live", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (now.live) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp), Arrangement.spacedBy(16.dp)) {
                    if (now.talks) Button({ touched++; cameras.talk(!now.talking) }, Modifier.height(76.dp).widthIn(min = 220.dp), enabled = !muted) {
                        Icon(painterResource(R.drawable.ic_mic), null, Modifier.size(28.dp))
                        Text(if (muted) "Microphone is off" else if (now.talking) "Stop talking" else "Talk", Modifier.padding(start = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(cameras::close, Modifier.height(76.dp).widthIn(min = 160.dp)) { Text("Close", fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

/** Unlike the library's own, this can move and fade along with everything else. */
@SuppressLint("ViewConstructor")
private class VideoView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener, VideoSink {
    private val renderer = EglRenderer("camera").apply { init(Video.egl.eglBaseContext, EglBase.CONFIG_PLAIN, GlRectDrawer()) }
    init { surfaceTextureListener = this }

    override fun onFrame(frame: VideoFrame) = renderer.onFrame(frame)
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { shape(width, height); renderer.createEglSurface(surface) }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = shape(width, height)
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val done = CountDownLatch(1)
        renderer.releaseEglSurface(done::countDown)
        // It must not be drawn to once this returns.
        done.await(1, TimeUnit.SECONDS)
        return true
    }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    private fun shape(width: Int, height: Int) = renderer.setLayoutAspectRatio(width.toFloat() / height)
    fun release() = renderer.release()
}
