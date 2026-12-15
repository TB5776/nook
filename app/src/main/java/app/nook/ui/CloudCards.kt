package app.nook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.data.Cloud

/** On top of the home screen: "add this Nook to …'s account?", and messages from the web app or other rooms. */
@Composable
fun CloudCards(cloud: Cloud, modifier: Modifier) {
    val status by cloud.status.collectAsState()
    val notes by cloud.notes.collectAsState()
    Column(modifier.padding(top = 24.dp).widthIn(max = 640.dp).fillMaxWidth(0.9f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AnimatedVisibility(status.claimBy != null, enter = slideInVertically() + fadeIn(), exit = slideOutVertically() + fadeOut()) {
            Card {
                Text("Add this Nook to an account?", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("${status.claimBy ?: ""} asked from a phone on this Wi‑Fi. They'll be able to change its settings, send it photos and messages.",
                    fontSize = 18.sp, color = Palette.Quiet, lineHeight = 24.sp)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton({ cloud.answerClaim(false) }, Modifier.height(56.dp)) { Text("Not now", fontSize = 18.sp) }
                    Button({ cloud.answerClaim(true) }, Modifier.height(56.dp)) { Text("Add", fontSize = 18.sp) }
                }
            }
        }
        for (note in notes) androidx.compose.runtime.key(note.id) {
            Card(Modifier.clickable(role = Role.Button, onClickLabel = "Dismiss") { cloud.dismiss(note) }) {
                Text(if (note.from.isEmpty()) "Message" else "Message from ${note.from}", fontSize = 16.sp, color = Palette.Quiet, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(note.text, fontSize = 26.sp, lineHeight = 32.sp)
                Spacer(Modifier.height(8.dp))
                Text("Tap to dismiss", fontSize = 14.sp, color = Palette.Quiet)
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().shadow(12.dp, RoundedCornerShape(28.dp)).background(Palette.Raised, RoundedCornerShape(28.dp))
            .then(modifier).padding(24.dp),
        content = content,
    )
}
