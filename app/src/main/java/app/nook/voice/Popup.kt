package app.nook.voice

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings as SystemSettings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.nook.MainActivity
import app.nook.NookApp
import app.nook.Phase
import app.nook.Show
import app.nook.data.Apps
import app.nook.data.Item
import app.nook.music.NowPlaying
import app.nook.ui.FloatingWindow
import app.nook.ui.Island
import app.nook.ui.IslandActions
import app.nook.ui.Talk
import app.nook.ui.TimerScreen
import app.nook.ui.segments
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Nook over other apps: a small window for the conversation and any timers, or the whole screen when one finishes. */
class Popup(private val context: Context, private val app: NookApp, private val assistant: Assistant) {
    private enum class Kind { NONE, ISLAND, FINISHED }
    private var shown: FloatingWindow? = null
    /** Swiped away, until the user next comes home or asks for something. */
    private val tucked = MutableStateFlow(false)

    private data class Contents(val items: List<Item>, val music: NowPlaying?)

    /** What's worth showing over another app. A video would only be covered up by its own name. */
    private val contents = combine(app.schedule.items, app.player.now, tucked, app.homeVisible) { items, music, away, _ ->
        val heard = music?.takeIf { it.packageName == null || it.packageName != app.opened && Apps.playsAudio(context, it.packageName) }
        if (away) Contents(items.filter { it.ringing }, null) else Contents(items.filter { it.ringing || it.kind == Item.Kind.TIMER }, heard)
    }

    /** Shows and hides the window until cancelled. */
    suspend fun run() = coroutineScope {
        launch { app.homeVisible.collect { if (it) tucked.value = false } }
        launch { app.conversation.collect { if (it.phase != Phase.IDLE) tucked.value = false } }
        val allowed = combine(app.homeVisible, app.settings.values, app.covered) { home, prefs, covered -> !home && !covered && prefs.showOverApps }
        combine(allowed, app.conversation, contents) { yes, conversation, now ->
            when {
                !yes -> Kind.NONE
                conversation.phase == Phase.IDLE && now.items.any { it.ringing && it.kind == Item.Kind.TIMER } -> Kind.FINISHED
                conversation.phase != Phase.IDLE || now.items.isNotEmpty() || now.music != null -> Kind.ISLAND
                else -> Kind.NONE
            }
        }.distinctUntilChanged().collect { kind ->
            hide()
            if (kind != Kind.NONE && SystemSettings.canDrawOverlays(context)) shown = if (kind == Kind.ISLAND) island() else finished()
        }
    }

    private val actions = IslandActions(
        app.player, onPlayer = { open(Show.PLAYER) }, onTimer = { open(Show.TIMER, it) }, onPause = assistant::pauseItem, onDismiss = assistant::dismissItem,
        onMute = { app.settings.change { it.copy(micMuted = !it.micMuted) } }, onTuck = { tucked.value = true },
    )

    private fun open(what: Show, timer: Long? = null) = app.startActivity(
        Intent(app, MainActivity::class.java).putExtra(MainActivity.SHOW, what.name).apply { if (timer != null) putExtra(MainActivity.TIMER, timer) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    )

    private fun island(): FloatingWindow? {
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touches outside it, and typing, still go to the app underneath.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (12 * context.resources.displayMetrics.density).toInt()
            title = "Nook"
        }
        val open = mutableStateOf<String?>(null)
        return FloatingWindow.open(context, layout, onOutside = { open.value = null }) {
            val now by contents.collectAsState(Contents(emptyList(), null))
            val talk by app.conversation.collectAsState()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val segments = segments(now.items, now.music, null)
                if (segments.isNotEmpty()) Island(segments, actions, open, animated = false)
                if (talk.phase != Phase.IDLE) Talk(talk, assistant::dismiss)
            }
        }
    }

    /** Over the app rather than instead of it, so stopping the noise puts them back where they were. */
    private fun finished(): FloatingWindow? {
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply { title = "Nook timer" }
        return FloatingWindow.open(context, layout) {
            val items by app.schedule.items.collectAsState()
            TimerScreen(items, null, {}, assistant::pauseItem, assistant::dismissItem, onClose = null)
        }
    }

    fun hide() {
        shown?.close()
        shown = null
    }
}
