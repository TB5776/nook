package app.nook.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PanelTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 34.sp, lineHeight = 40.sp)

/** Stops touches on empty parts of this reaching whatever is underneath. */
internal fun Modifier.blocksTouches() = pointerInput(Unit) { detectTapGestures { } }

/** Round where a joined-up row ends, and nearly square where its parts meet. The island is the same shape. */
internal fun joined(first: Boolean, last: Boolean, round: Dp, inner: Dp): RoundedCornerShape {
    val left = if (first) round else inner
    val right = if (last) round else inner
    return RoundedCornerShape(left, right, right, left)
}

/** A row of joined-up buttons, with one of them chosen, or none. Wraps onto another line when there isn't room,
 * as happens with the size slider turned up or on a narrow screen. */
@Composable
internal fun <T> Choices(options: List<T>, chosen: T?, label: (T) -> String, height: Dp = 56.dp, onChoose: (T) -> Unit) =
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { i, option ->
            val selected = option == chosen
            val fill by animateColorAsState(if (selected) Palette.Ink else Palette.Raised, tween(180, easing = Settle), label = "choice")
            Box(
                Modifier.height(height).clip(joined(i == 0, i == options.lastIndex, height / 2, height / 4.6f)).background(fill)
                    .selectable(selected, role = Role.RadioButton) { onChoose(option) }
                    // A little more at the round ends, where the curve eats into the space.
                    .padding(start = height * if (i == 0) 0.5f else 0.38f, end = height * if (i == options.lastIndex) 0.5f else 0.38f),
                contentAlignment = Alignment.Center,
            ) { Text(label(option), fontSize = (height.value * 0.34f).sp, fontWeight = FontWeight.Medium, color = if (selected) Palette.Ground else Palette.Ink) }
        }
    }

/** A switch with its label. The whole thing can be tapped. */
@Composable
internal fun Toggle(label: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.clip(RoundedCornerShape(16.dp)).toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Switch(on, null)
    Text(label, fontSize = 18.sp)
}

/** A slider in a thick bar, with an icon at the left and optionally at the right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BarSlider(name: String, icon: Int, value: Float, endIcon: Int? = null, onDone: (() -> Unit)? = null, onChange: (Float) -> Unit) = Row(
    Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(40.dp)).background(Palette.Raised).padding(horizontal = 28.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, Modifier.size(32.dp), tint = Palette.Ink)
    Slider(
        value, onChange, Modifier.weight(1f).semantics { contentDescription = name }, onValueChangeFinished = onDone,
        thumb = {
            Box(Modifier.size(40.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape).border(3.dp, Palette.Accent, CircleShape))
        },
        track = {
            Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Palette.Line)) {
                Box(Modifier.fillMaxWidth(it.value).fillMaxHeight().background(Palette.Accent))
            }
        },
    )
    if (endIcon != null) Icon(painterResource(endIcon), null, Modifier.size(40.dp), tint = Palette.Ink)
}

/** Like [BarSlider], for the size of everything on screen: a small A at the left, a large one at the right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SizeBar(value: Float, range: ClosedFloatingPointRange<Float>, onDone: (() -> Unit)? = null, onChange: (Float) -> Unit) = Row(
    Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(40.dp)).background(Palette.Raised).padding(horizontal = 28.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Text("A", fontSize = 16.sp, fontWeight = FontWeight.Medium)
    val filled = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    Slider(
        value, onChange, Modifier.weight(1f).semantics { contentDescription = "Size" }, valueRange = range, onValueChangeFinished = onDone,
        thumb = {
            Box(Modifier.size(40.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape).border(3.dp, Palette.Accent, CircleShape))
        },
        track = {
            Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Palette.Line)) {
                Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(Palette.Accent))
            }
        },
    )
    Text("A", fontSize = 32.sp, fontWeight = FontWeight.Medium)
}
