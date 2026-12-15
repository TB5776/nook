package app.nook.music

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * YouTube Music shows search results when asked to play something, and refuses to be told to start. So this presses
 * play on its top result, as a person would. It only looks at the screen in the few
 * seconds after someone asks for music, and ignores every other app. Android would let it see more, so keep it that way.
 */
class PlayPresser : AccessibilityService() {
    override fun onServiceConnected() { screen = ::getRootInActiveWindow }
    override fun onDestroy() { screen = null }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        /** What's on screen, or null while the service is off. */
        internal var screen: (() -> AccessibilityNodeInfo?)? = null
        val ready get() = screen != null

        fun needed(packageName: String) = packageName == TopResult.APP

        fun allowed(context: Context): Boolean {
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return on.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(context, PlayPresser::class.java) }
        }

        /** Waits for the results for [query] and plays the top one. Returns whether it found something to press. */
        suspend fun press(query: String): Boolean = TopResult.play(query) { screen?.invoke() }
    }
}

/** Finds the play button on YouTube Music's top result. Separate from the service so it can be tested without one. */
internal object TopResult {
    const val APP = "com.google.android.apps.youtube.music"
    private const val BOX = "$APP:id/search_edit_text"

    suspend fun play(query: String, screen: () -> AccessibilityNodeInfo?): Boolean = withTimeoutOrNull(15_000) {
        // Results for the last search can still be there for a moment, so wait until they've stopped changing.
        var seen: String? = null
        var same = 0
        while (true) {
            delay(250)
            val root = screen()?.takeIf { it.packageName == APP }
            val ours = root?.findAccessibilityNodeInfosByViewId(BOX)?.firstOrNull()?.text?.let { sameWords(it.toString(), query) } == true
            val buttons = if (root != null && ours) clickable(root) else emptyList()
            val best = choose(buttons.map { it.contentDescription.toString() })
            val now = if (best == null) null else buttons.joinToString { it.contentDescription } + texts(root!!)
            same = if (now != null && now == seen) same + 1 else 0
            seen = now
            if (best != null && same >= 3 && buttons[best].performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
        }
        true
    } ?: false

    /** It may put the artist first, whichever way round they were sent. */
    fun sameWords(a: String, b: String): Boolean {
        fun words(s: String) = s.lowercase().split(Regex("\\s+")).filter(String::isNotEmpty).sorted()
        return words(a) == words(b)
    }

    /** An artist has "Shuffle play" and "Start mix". Songs, albums and playlists have "Play …". */
    fun choose(labels: List<String>): Int? =
        labels.indexOf("Start mix").takeIf { it >= 0 }
            ?: labels.indexOfFirst { it == "Play" || it.startsWith("Play ") }.takeIf { it >= 0 }
            ?: labels.indexOf("Shuffle play").takeIf { it >= 0 }

    /** The results' own buttons have no id. The ones that do belong to the search bar and the player. */
    private fun clickable(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
        all(root).filter { it.isClickable && it.isVisibleToUser && it.viewIdResourceName == null && !it.contentDescription.isNullOrEmpty() }.toList()

    private fun texts(root: AccessibilityNodeInfo) = all(root).filter { it.viewIdResourceName == null }.mapNotNull { it.text }.joinToString()

    private fun all(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(all(it)) }
    }
}
