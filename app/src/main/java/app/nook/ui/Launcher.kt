package app.nook.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.nook.data.Apps
import app.nook.data.InstalledApp
import app.nook.data.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Null until they've been looked up. */
@Composable
internal fun rememberInstalledApps(): List<InstalledApp>? {
    val context = LocalContext.current
    return produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.Default) { Apps.installed(context) } }.value
}

/** Audio and video apps, then whichever others the user has added. */
@Composable
fun Launcher(added: Set<String>, onAddApps: () -> Unit, onOpened: (String) -> Unit) {
    val context = LocalContext.current
    val apps = rememberInstalledApps()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item {
            Column(Modifier.padding(horizontal = 40.dp)) {
                PanelTitle("Launcher")
                Spacer(Modifier.height(4.dp))
                Text("You can add other apps in Settings. They’ll appear at the end of this list.", color = Palette.Quiet, fontSize = 18.sp)
            }
        }
        if (apps != null) items(Shelf.entries) { shelf ->
            val here = apps.filter { it.shelf == shelf && (shelf != Shelf.OTHER || it.packageName in added) }
            Column {
                Text(shelf.title, Modifier.padding(horizontal = 40.dp), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                if (here.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 28.dp)) {
                    items(here, key = { it.packageName }) { app ->
                        AppTile(app) {
                            context.packageManager.getLaunchIntentForPackage(app.packageName)?.let { onOpened(app.packageName); context.startActivity(it) }
                        }
                    }
                }
                else if (shelf == Shelf.OTHER) TextButton(onAddApps, Modifier.padding(start = 28.dp).height(56.dp)) { Text("Add apps", fontSize = 18.sp) }
                else Text("No ${shelf.title.lowercase()} apps installed", Modifier.padding(horizontal = 40.dp), color = Palette.Quiet, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun AppTile(app: InstalledApp, onClick: () -> Unit) {
    Column(Modifier.width(124.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AppIcon(app.packageName, Modifier.size(72.dp))
        Spacer(Modifier.height(10.dp))
        Text(app.label, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun AppIcon(packageName: String, modifier: Modifier) {
    val context = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try { context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap() }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
        }
    }
    Box(modifier) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}
