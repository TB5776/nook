package app.nook.voice

import android.content.Context
import java.io.File

/** Some speech libraries only read real files, so this copies a folder out of the APK. Does nothing if it's there already. */
internal fun unpack(context: Context, asset: String, name: String): File {
    val target = File(context.filesDir, name)
    val marker = File(target, "complete")
    // A new version of Nook can bring new files.
    val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
    if (runCatching { marker.readText() }.getOrNull() != installed) {
        target.deleteRecursively()
        copy(context, asset, target)
        marker.writeText(installed)
    }
    return target
}

private fun copy(context: Context, asset: String, to: File) {
    val children = context.assets.list(asset).orEmpty()
    if (children.isEmpty()) context.assets.open(asset).use { input -> to.outputStream().use { input.copyTo(it) } }
    else { to.mkdirs(); children.forEach { copy(context, "$asset/$it", File(to, it)) } }
}
