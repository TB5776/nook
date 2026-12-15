package app.nook.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.WindowManager
import app.nook.NookApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Something drawn over other apps. Needs Android's permission to display over them. */
class FloatingWindow private constructor(private val windows: WindowManager, private val view: ComposeView, private val owner: Owner) {
    /** Compose needs these from whatever it's drawn in, and there's no activity here to have them. */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle get() = registry
        override val savedStateRegistry get() = saved.savedStateRegistry
        fun start() { saved.performRestore(Bundle()); registry.currentState = Lifecycle.State.RESUMED }
        fun end() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    fun close() {
        owner.end()
        windows.removeView(view)
    }

    companion object {
        fun open(context: Context, layout: WindowManager.LayoutParams, onOutside: (() -> Unit)? = null, content: @Composable () -> Unit): FloatingWindow? {
            val windows = context.getSystemService(WindowManager::class.java)
            val owner = Owner().apply { start() }
            val view = ComposeView(context).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    // Same size as the home screen, following the slider in Settings.
                    val scale = (context.applicationContext as? NookApp)?.settings?.values?.collectAsState()?.value?.uiScale ?: 1f
                    NookTheme(dark = true, uiScale = scale, content = content)
                }
            }
            if (onOutside != null) {
                layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                @SuppressLint("ClickableViewAccessibility") // Only notices touches meant for something else.
                view.setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) onOutside(); false }
            }
            return try {
                windows.addView(view, layout)
                FloatingWindow(windows, view, owner)
            } catch (e: WindowManager.BadTokenException) {
                Log.w("Nook", "Not allowed to show over other apps", e)
                owner.end()
                null
            }
        }
    }
}
