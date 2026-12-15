package app.nook.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

enum class Shelf(val title: String) { AUDIO("Audio"), VIDEO("Video"), OTHER("Other apps") }

data class InstalledApp(val label: String, val packageName: String, val shelf: Shelf)

object Apps {
    /** Well-known apps that don't declare a category, or declare an unhelpful one. */
    private val known = mapOf(
        "com.amazon.mp3" to Shelf.AUDIO, "com.google.android.apps.youtube.music" to Shelf.AUDIO,
        "com.spotify.music" to Shelf.AUDIO, "com.apple.android.music" to Shelf.AUDIO,
        "com.google.android.youtube" to Shelf.VIDEO, "com.netflix.mediaclient" to Shelf.VIDEO,
        "com.amazon.avod.thirdpartyclient" to Shelf.VIDEO,
    )

    fun installed(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launchable, 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .map { InstalledApp(pm.getApplicationLabel(it).toString(), it.packageName, shelf(it)) }
            .sortedBy { it.label.lowercase() }
    }

    fun playsAudio(context: Context, packageName: String) = try {
        shelf(context.packageManager.getApplicationInfo(packageName, 0)) == Shelf.AUDIO
    } catch (_: PackageManager.NameNotFoundException) { false }

    private fun shelf(info: ApplicationInfo) = known[info.packageName] ?: when (info.category) {
        ApplicationInfo.CATEGORY_AUDIO -> Shelf.AUDIO
        ApplicationInfo.CATEGORY_VIDEO -> Shelf.VIDEO
        else -> Shelf.OTHER
    }

    /**
     * Index of the best label for what was said. Brand names often aren't in the speech model's vocabulary
     * ("spot a fly"), so compare letters with the spaces removed and allow a few to differ.
     */
    fun match(spoken: String, labels: List<String>): Int? {
        fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val said = squash(spoken)
        if (said.isEmpty()) return null
        val names = labels.map(::squash)
        names.indexOf(said).takeIf { it >= 0 }?.let { return it }
        if (said.length >= 4) {
            names.withIndex().filter { said in it.value }.minByOrNull { it.value.length }?.let { return it.index }
        }
        // Roughly by sound: "spotty fi" and "Spotify" both become "spotifi".
        fun sound(s: String) = s.replace('y', 'i').replace("ph", "f").replace(Regex("(.)\\1+"), "$1")
        val heard = sound(said)
        return names.map(::sound).withIndex().map { it.index to distance(heard, it.value).toDouble() / maxOf(heard.length, it.value.length, 1) }
            .minByOrNull { it.second }?.takeIf { it.second <= 0.34 }?.first
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            row = next
        }
        return row[b.length]
    }
}
