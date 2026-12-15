package app.nook.music

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore

/** "Bohemian Rhapsody by Queen", "songs by Queen", an album, or just "some jazz". */
data class MusicRequest(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val query: String = listOfNotNull(title ?: album, artist).joinToString(" "),
) {
    /** The form Android's "play from search" expects. */
    internal fun extras() = Bundle().apply {
        putString(SearchManager.QUERY, query)
        putString(MediaStore.EXTRA_MEDIA_FOCUS, when {
            title != null -> "vnd.android.cursor.item/audio"
            album != null -> MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE
            artist != null -> MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE
            else -> "vnd.android.cursor.item/*"
        })
        title?.let { putString(MediaStore.EXTRA_MEDIA_TITLE, it) }
        artist?.let { putString(MediaStore.EXTRA_MEDIA_ARTIST, it) }
        album?.let { putString(MediaStore.EXTRA_MEDIA_ALBUM, it) }
    }
}

data class MusicApp(val packageName: String, val label: String)

object MusicApps {
    /** The order to try them in when the user hasn't picked one. */
    private val preferred = listOf("com.amazon.mp3", "com.google.android.apps.youtube.music", "com.spotify.music", "com.apple.android.music")

    /** Apps that can be asked to play something by name, best first. */
    fun installed(context: Context): List<MusicApp> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH), 0)
            .map { it.activityInfo.applicationInfo }.filter { it.packageName != context.packageName }.distinctBy { it.packageName }
            .map { MusicApp(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { app -> preferred.indexOf(app.packageName).let { if (it < 0) preferred.size else it } }
    }

    /** The one the user picked, or the best there is if they haven't or it's been uninstalled. */
    fun default(installed: List<MusicApp>, picked: String) = installed.firstOrNull { it.packageName == picked } ?: installed.firstOrNull()

    fun intent(packageName: String, request: MusicRequest): Intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        .setPackage(packageName).putExtras(request.extras()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
