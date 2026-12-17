package app.nook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.data.Updater
import kotlinx.coroutines.delay

/**
 * Covers the screen while an update installs, so the restart that follows doesn't come out of nowhere.
 * Android restarts Nook when it's done, which clears it.
 */
@Composable
fun UpdatingScreen(modifier: Modifier = Modifier) {
    val installing by Updater.installing.collectAsState()
    // If Android never answers, don't leave the screen covered for good.
    var gaveUp by remember { mutableStateOf(false) }
    LaunchedEffect(installing) {
        gaveUp = false
        if (installing) { delay(GIVE_UP_MS); gaveUp = true }
    }
    AnimatedVisibility(installing && !gaveUp, modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize().background(Palette.Ground)
                // Swallow taps, so nothing behind it starts while the app is being replaced.
                .clickable(remember { MutableInteractionSource() }, null, onClick = {}),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Robot(Mood.THINKING, Modifier.size(240.dp, 200.dp))
                Text("Nook is updating…", fontSize = 44.sp, fontWeight = FontWeight.Medium, color = Palette.Ink)
                Text("Wait a sec", fontSize = 24.sp, color = Palette.Quiet)
            }
        }
    }
}

// Long enough for someone to notice the install box and tap it; a cancel or failure takes the screen down sooner.
private const val GIVE_UP_MS = 10 * 60_000L
