package app.nook.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.data.Item

@Composable
internal fun Compact(item: Item, now: Long) = Row {
    if (item.label.isNotEmpty() || item.kind == Item.Kind.REMINDER) {
        Text(item.title(), fontSize = 18.sp, color = Palette.Quiet, maxLines = 1)
        Spacer(Modifier.width(8.dp))
    }
    if (item.kind == Item.Kind.TIMER) Remaining(item, now, 18)
}

@Composable
internal fun Remaining(item: Item, now: Long, size: Int) = Text(
    if (item.ringing) "Done" else countdown(item.left(now)),
    color = if (item.paused) Palette.Quiet else Palette.Accent, fontSize = size.sp, fontWeight = FontWeight.SemiBold,
    style = androidx.compose.ui.text.TextStyle(fontFamily = TextFont, fontFeatureSettings = "tnum"),
)

fun Item.title() = when {
    kind == Item.Kind.REMINDER -> app.nook.brain.Phrases.flipPerson(label).replaceFirstChar(Char::uppercase)
    label.isEmpty() -> "Timer"
    else -> label.replaceFirstChar(Char::uppercase)
}

/** Rounds up, so a timer reads 0:01 until the moment it finishes. */
fun countdown(ms: Long): String {
    val s = ((ms + 999) / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
