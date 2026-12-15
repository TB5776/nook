package app.nook.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** From the top, the bottom and the right. */
enum class Panel { QUICK, LAUNCHER, HOME }

/** Which panel is out, and how far. Follows the finger, then settles open or shut. */
@Stable
class PanelState(private val scope: CoroutineScope) {
    var panel by mutableStateOf<Panel?>(null)
        private set
    /** 0 is hidden, 1 is fully open. */
    var progress by mutableFloatStateOf(0f)
        private set
    /** How far it travels, which for the home page is the width. Null until the panel has been laid out for the first time, so a drag can't be measured against it yet. */
    internal var height: Float? = null
    private var settling: Job? = null
    /** Where it last came to rest. */
    private var settled = 0f

    fun drag(dy: Float) = pull(if (dy > 0) Panel.QUICK else Panel.LAUNCHER, dy)
    fun dragAcross(dx: Float) = pull(if (dx < 0) Panel.HOME else null, dx)

    private fun pull(starts: Panel?, by: Float) {
        val current = panel ?: (starts ?: return).also { panel = it }
        if ((current == Panel.HOME) != (starts == null || starts == Panel.HOME)) return
        settling?.cancel()
        val full = height ?: return
        progress = (progress + (if (current == Panel.QUICK) by else -by) / full).coerceIn(0f, 1f)
    }

    fun release(velocity: Float) { if (panel != Panel.HOME) letGo(if (panel == Panel.QUICK) velocity else -velocity) }
    fun releaseAcross(velocity: Float) { if (panel == Panel.HOME) letGo(-velocity) }

    private fun letGo(opening: Float) {
        if (panel == null) return
        // Wide as it is, the home page shouldn't need dragging nearly halfway.
        val enough = if (panel == Panel.HOME) 0.25f else 0.4f
        val wasOpen = settled == 1f
        settle(if (opening > FLICK) 1f else if (opening < -FLICK) 0f else if (progress > (if (wasOpen) 1 - enough else enough)) 1f else 0f)
    }

    fun open(which: Panel) {
        if (panel != which) {
            progress = 0f
            height = null
        }
        panel = which
        settle(1f)
    }

    fun close() = settle(0f)

    private fun settle(target: Float) {
        settling?.cancel()
        settling = scope.launch {
            animate(progress, target, animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) { v, _ -> progress = v.coerceIn(0f, 1f) }
            settled = target
            if (target == 0f) {
                panel = null
                height = null
            }
        }
    }

    private companion object { const val FLICK = 500f }
}

/** Lets a list inside the launcher push the panel down once it has been scrolled back to the top. */
private class HandOver(private val state: PanelState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (state.progress >= 1f || source != NestedScrollSource.UserInput) return Offset.Zero
        state.drag(available.y)
        return Offset(0f, available.y)
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        state.drag(available.y)
        return Offset(0f, available.y)
    }
    override suspend fun onPreFling(available: Velocity): Velocity {
        if (state.progress >= 1f) return Velocity.Zero
        state.release(available.y)
        return available
    }
}

@Composable
fun rememberPanelState(): PanelState {
    val scope = rememberCoroutineScope()
    return remember { PanelState(scope) }
}

/** Drags anywhere on this pull a panel out, or push it back. */
@Composable
fun Modifier.pullsPanels(state: PanelState) =
    draggable(rememberDraggableState(state::drag), Orientation.Vertical, onDragStopped = { state.release(it) })
        .draggable(rememberDraggableState(state::dragAcross), Orientation.Horizontal, onDragStopped = { state.releaseAcross(it) })

/** Draws whichever panel is out over the clock, which stays visible behind it. */
@Composable
fun Panels(state: PanelState, quick: @Composable () -> Unit, launcher: @Composable () -> Unit, home: @Composable () -> Unit) {
    val panel = state.panel ?: return
    if (panel == Panel.HOME) return Box(
        Modifier.fillMaxSize().onSizeChanged { state.height = it.width.toFloat().coerceAtLeast(1f) }
            .graphicsLayer { translationX = (1f - state.progress) * size.width }
            .background(Palette.Ground).blocksTouches().pullsPanels(state),
    ) { home() }
    val top = panel == Panel.QUICK
    val shape = if (top) RoundedCornerShape(bottomStart = 40.dp, bottomEnd = 40.dp) else RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = state.progress }.background(Color.Black.copy(alpha = 0.28f))
            .pointerInput(Unit) { detectTapGestures { state.close() } }.pullsPanels(state))
        Column(
            Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth()
                .then(if (top) Modifier else Modifier.height(maxHeight * 0.7f))
                .onSizeChanged { state.height = it.height.toFloat().coerceAtLeast(1f) }
                .graphicsLayer { translationY = (1f - state.progress) * size.height * (if (top) -1 else 1) }
                .shadow(24.dp, shape).clip(shape).background(Palette.Ground)
                .blocksTouches()
                .pullsPanels(state),
        ) {
            if (!top) Handle()
            Box(if (top) Modifier else Modifier.weight(1f).nestedScroll(remember(state) { HandOver(state) })) { if (top) quick() else launcher() }
            if (top) Handle()
        }
    }
}

@Composable
private fun ColumnScope.Handle() = Box(
    Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp).size(56.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(Palette.Line),
)
