package app.nook.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import app.nook.Conversation
import app.nook.MicState
import app.nook.Phase
import app.nook.R
import app.nook.command.MediaAction
import app.nook.data.Item
import app.nook.music.NowPlaying
import app.nook.music.Player
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the island can do. The same on the home screen and over other apps. */
class IslandActions(
    val player: Player,
    /** The whole screen for the music, or for a timer. */
    val onPlayer: () -> Unit,
    val onTimer: (Long) -> Unit,
    val onPause: (Long, Boolean) -> Unit,
    val onDismiss: (Long) -> Unit,
    val onMute: () -> Unit,
    val onFixMic: () -> Unit = {},
    val onAlarms: () -> Unit = {},
    /** Swiped away. Null where it always stays, like the home screen. */
    val onTuck: (() -> Unit)? = null,
)

/** One thing the island is showing, in the order they sit side by side. */
internal sealed interface Segment {
    data class Notice(val text: String, val fix: Boolean) : Segment
    data class Music(val now: NowPlaying) : Segment
    data class Scheduled(val item: Item) : Segment
    data class More(val count: Int) : Segment
    /** An alarm that will be back, and when. */
    data class Snoozed(val until: String) : Segment

    /** Identifies it from one moment to the next, so whichever was opened stays open. */
    val key get() = when (this) { is Music -> "music"; is Scheduled -> "item ${item.id}"; is Notice -> "notice"; is More -> "more"; is Snoozed -> "snoozed" }
}

/** Music first, then timers, soonest first. Only so many fit across the top. */
internal fun segments(items: List<Item>, music: NowPlaying?, mic: MicState?, snoozed: String? = null): List<Segment> {
    val notice = when (mic) {
        MicState.Muted -> Segment.Notice("Mic off", false)
        MicState.NeedsPermission -> Segment.Notice("Tap to allow the microphone", true)
        is MicState.Failed -> Segment.Notice(mic.why, false)
        MicState.Starting, MicState.Listening, null -> null
    }
    val due = items.filter { it.kind == Item.Kind.TIMER || it.ringing }
    val fit = if (music != null) 2 else 3
    return listOfNotNull(notice, snoozed?.let(Segment::Snoozed), music?.let(Segment::Music)) + due.take(fit).map(Segment::Scheduled) +
        listOfNotNull((due.size - fit).takeIf { it > 0 }?.let(Segment::More))
}

/**
 * The black island at the top of the screen. Each thing on it is its own segment: tap one and it grows into its
 * card, with the others out of the way until it's folded up again. Tap the card for the whole screen. [open] is the
 * key of the opened one. [animated] is off in floating windows, which can't resize smoothly, so there only the
 * contents move.
 */
@Composable
internal fun Island(segments: List<Segment>, actions: IslandActions, open: MutableState<String?>, animated: Boolean, modifier: Modifier = Modifier) = AlwaysDark {
    var touches by remember { mutableIntStateOf(0) }
    val opened = segments.firstOrNull { it.key == open.value }
    LaunchedEffect(opened?.key, touches) {
        // Folds itself up again once it's been left alone, or once what was open has finished.
        if (opened != null) delay(10_000)
        open.value = null
    }
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1_000 - value % 1_000) } }
    val shown = if (animated || opened == null) segments else listOf(opened)
    val growth = shown.map { segment ->
        key(segment.key) { animateFloatAsState(if (segment === opened) 1f else 0f, if (animated) spring(0.86f, 420f) else snap(), label = "growth") }
    }

    Layout({
        shown.forEachIndexed { i, segment ->
            key(segment.key) {
                Blob(segment, now, segment === opened, first = i == 0, last = i == shown.lastIndex, alone = segments.size == 1, growth[i], actions,
                    // Goes as another grows over it.
                    fade = { 1f - 2.5f * (growth.filterIndexed { j, _ -> j != i }.maxOfOrNull { it.value } ?: 0f) },
                    onOpen = { open.value = segment.key }) { touches++ }
            }
        }
    }, modifier
        .then(if (opened != null || actions.onTuck != null) Modifier.pointerInput(opened == null) {
            var moved = 0f
            detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = {
                if (moved < -24.dp.toPx()) if (open.value != null) open.value = null else actions.onTuck?.invoke()
            }) { change, by -> change.consume(); moved += by }
        } else Modifier)) { parts, limits ->
        val placed = parts.map { it.measure(Constraints(maxWidth = limits.maxWidth)) }
        val gap = 4.dp.roundToPx()
        val grown = growth.map { it.value.coerceIn(0f, 1f) }
        val card = placed.indices.maxByOrNull { grown[it] }?.takeIf { grown[it] > 0 }
        val g = card?.let { grown[it] } ?: 0f
        val row = placed.sumOf { it.width + gap } - gap
        val width = (if (card == null) row else (row + (placed[card].width - row) * g).roundToInt()).coerceIn(0, limits.maxWidth)
        val height = if (card != null) placed[card].height else placed.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = (width - row) / 2f
            placed.forEachIndexed { i, part ->
                val mine = if (i == card) g else 0f
                // Left out once it can't be seen, so it can't be touched either.
                if (i == card || g < 0.4f) part.place((x + ((width - part.width) / 2f - x) * mine).roundToInt(), 0, zIndex = mine)
                x += part.width + gap
            }
        }
    }
}

/** One segment, closed or opened out into its card. */
@Composable
private fun Blob(
    segment: Segment, now: Long, open: Boolean, first: Boolean, last: Boolean, alone: Boolean, growth: State<Float>,
    actions: IslandActions, fade: () -> Float, onOpen: () -> Unit, onTouch: () -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val arrived = remember { Animatable(0.8f) }
    LaunchedEffect(Unit) { arrived.animateTo(1f, spring(0.7f, 500f)) }
    val squeeze by animateFloatAsState(if (pressed) 0.96f else 1f, spring(0.6f, 700f), label = "press")
    val g = growth.value.coerceIn(0f, 1f)
    var small by remember { mutableStateOf(IntSize.Zero) }
    val left = lerp(if (first) 39.dp else 13.dp, 42.dp, g)
    val right = lerp(if (last) 39.dp else 13.dp, 42.dp, g)
    Box(
        Modifier.graphicsLayer { val s = squeeze * arrived.value; scaleX = s; scaleY = s; alpha = minOf((arrived.value - 0.8f) * 5, fade()).coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(left, right, right, left)).background(Color.Black)
            .combinedClickable(touch, null, onLongClickLabel = "Mute or unmute the microphone", onLongClick = actions.onMute, onClickLabel = "Open") {
                when (segment) {
                    is Segment.Notice -> if (segment.fix) actions.onFixMic()
                    is Segment.Music -> if (open) actions.onPlayer() else onOpen()
                    is Segment.Scheduled -> if (segment.item.kind != Item.Kind.TIMER) actions.onDismiss(segment.item.id)
                        else if (open) actions.onTimer(segment.item.id) else onOpen()
                    is Segment.Snoozed -> actions.onAlarms()
                    is Segment.More -> Unit
                }
            },
        Alignment.Center,
    ) {
        // The card is scaled to whatever room there is, so nothing is ever cut off on the way.
        Layout({
            Box(Modifier.graphicsLayer { alpha = (1f - g * 4f).coerceIn(0f, 1f) }) {
                if (g < 1f) Box(Modifier.height(78.dp).padding(start = if (first) 26.dp else 22.dp, end = if (last) 30.dp else 22.dp), Alignment.Center) { Closed(segment, now, alone) }
            }
            if (open || g > 0f) Box {
                if (segment is Segment.Music) MusicCard(segment.now, actions, onTouch)
                else if (segment is Segment.Scheduled) TimerBar(segment.item, now, actions, onTouch)
            }
        }) { parts, limits ->
            val closed = parts[0].measure(limits)
            val card = parts.getOrNull(1)?.measure(limits)
            // Once open the closed one is gone, so remember how big it was.
            if (g < 1f) small = IntSize(closed.width, closed.height)
            val width = if (card == null) closed.width else (small.width + (card.width - small.width) * g).roundToInt()
            val height = if (card == null) closed.height else (small.height + (card.height - small.height) * g).roundToInt()
            layout(width, height) {
                closed.place((width - closed.width) / 2, (height - closed.height) / 2)
                card?.placeWithLayer((width - card.width) / 2, (height - card.height) / 2) {
                    val fit = minOf(width.toFloat() / card.width, height.toFloat() / card.height)
                    scaleX = fit; scaleY = fit
                    alpha = ((g - 0.2f) * 2f).coerceIn(0f, 1f)
                }
            }
        }
    }
}

@Composable
private fun Closed(segment: Segment, now: Long, alone: Boolean) = when (segment) {
    is Segment.Notice -> Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_mic_off), null, Modifier.size(22.dp), tint = Palette.Accent)
        Spacer(Modifier.width(10.dp))
        Text(segment.text, Modifier.widthIn(max = 320.dp), fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    is Segment.Snoozed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Line("Snoozed", Palette.Ink, 19, FontWeight.SemiBold)
        Line("until ${segment.until}", Palette.Accent, 19, FontWeight.SemiBold)
    }
    is Segment.Music -> Row(verticalAlignment = Alignment.CenterVertically) {
        // Side by side there's only room for the words.
        if (alone) { Cover(segment.now.art, Modifier.size(54.dp).clip(RoundedCornerShape(10.dp))); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.widthIn(max = if (alone) 340.dp else 260.dp)) {
            Line(segment.now.title, if (segment.now.playing || segment.now.loading) Palette.Ink else Palette.Quiet, 21, FontWeight.SemiBold)
            Line(segment.now.artist.ifEmpty { segment.now.source }, Palette.Quiet, 18, FontWeight.Normal)
        }
        if (alone) { Spacer(Modifier.width(22.dp)); Bars(segment.now) }
    }
    is Segment.Scheduled -> Column(Modifier.widthIn(min = 64.dp, max = 260.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val item = segment.item
        if (item.kind == Item.Kind.TIMER) {
            Line(item.title(), Palette.Ink, 19, FontWeight.SemiBold)
            Remaining(item, now, 22)
        } else {
            Line(item.title(), Palette.Ink, 18, FontWeight.SemiBold)
            Line("Tap to clear", Palette.Quiet, 15, FontWeight.Normal)
        }
    }
    is Segment.More -> Text("+${segment.count}", color = Palette.Quiet, fontSize = 19.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Line(text: String, color: Color, size: Int, weight: FontWeight) =
    Text(text, color = color, fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun MusicCard(music: NowPlaying, actions: IslandActions, onTouch: () -> Unit) = Column(
    Modifier.width(580.dp).padding(start = 30.dp, top = 28.dp, end = 30.dp, bottom = 18.dp),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Cover(music.art, Modifier.size(96.dp).clip(RoundedCornerShape(18.dp)))
        Column(Modifier.weight(1f)) {
            Line(music.title, Palette.Ink, 25, FontWeight.Bold)
            if (music.artist.isNotEmpty()) Line(music.artist, Palette.Ink, 21, FontWeight.Normal)
            Line(music.source, Palette.Quiet, 17, FontWeight.Normal)
        }
        Bars(music)
    }
    Spacer(Modifier.height(18.dp))
    if (music.duration > 0) ProgressLine(music, actions.player, onTouch)
    else Text(if (music.loading) "Connecting" else if (!music.live) "" else if (music.playing) "Live" else "Paused",
        Modifier.align(Alignment.CenterHorizontally), color = Palette.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp), Arrangement.spacedBy(44.dp), Alignment.CenterVertically) {
        val on = music.playing || music.loading
        fun press(action: MediaAction) { onTouch(); actions.player.control(action) }
        if (music.canSkip) Control(R.drawable.ic_rewind, "Previous", 46) { press(MediaAction.PREVIOUS) }
        Control(if (on) R.drawable.ic_pause else R.drawable.ic_play, if (on) "Pause" else "Play", 54) { press(if (on) MediaAction.PAUSE else MediaAction.PLAY) }
        if (music.canSkip) Control(R.drawable.ic_forward, "Next", 46) { press(MediaAction.NEXT) }
    }
}

@Composable
private fun Control(icon: Int, name: String, size: Int, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(68.dp)) { Icon(painterResource(icon), name, Modifier.size(size.dp), tint = Palette.Ink) }

@Composable
private fun TimerBar(item: Item, now: Long, actions: IslandActions, onTouch: () -> Unit) = Row(
    Modifier.width(460.dp).height(86.dp).padding(start = 14.dp, end = 32.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    val colour = if (item.paused) Palette.Quiet else Palette.Accent
    if (!item.ringing) Round(if (item.paused) R.drawable.ic_play else R.drawable.ic_pause, if (item.paused) "Resume" else "Pause", Palette.Accent, Palette.Accent.copy(alpha = 0.24f)) {
        onTouch()
        actions.onPause(item.id, !item.paused)
    }
    Round(R.drawable.ic_close, "Cancel timer", Palette.Ink, Palette.Raised) { actions.onDismiss(item.id) }
    Row(Modifier.weight(1f), Arrangement.End) {
        Text(item.title(), Modifier.weight(1f, fill = false).alignByBaseline(), color = colour, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(10.dp))
        Text(if (item.ringing) "Done" else countdown(item.left(now)), Modifier.alignByBaseline(), color = colour, fontSize = 42.sp, maxLines = 1, softWrap = false,
            style = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun Round(icon: Int, name: String, tint: Color, fill: Color, onClick: () -> Unit) =
    Box(Modifier.size(58.dp).clip(CircleShape).background(fill).clickable(onClickLabel = name, onClick = onClick), Alignment.Center) {
        Icon(painterResource(icon), name, Modifier.size(28.dp), tint = tint)
    }

/** Little bars that dance while it plays, in the artwork's own colour. */
@Composable
private fun Bars(now: NowPlaying) {
    val colour = remember(now.art) { now.art?.let(::vivid) ?: Color.White }
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(now.playing) {
        // About twelve times a second is plenty, and easy on a slow processor.
        while (now.playing) { delay(80); phase.floatValue += 0.42f }
    }
    val lively by animateFloatAsState(if (now.playing) 1f else 0f, label = "bars")
    Canvas(Modifier.size(30.dp, 28.dp)) {
        val wide = size.width / 7.6f
        repeat(4) { i ->
            val wave = 0.55f + 0.28f * sin(phase.floatValue * (1.1f + i * 0.23f) + i * 1.9f) + 0.17f * sin(phase.floatValue * 2.3f + i)
            val tall = wide + (size.height - wide) * wave * lively
            drawRoundRect(colour, Offset(i * wide * 2.2f, (size.height - tall) / 2), Size(wide, tall), CornerRadius(wide / 2), alpha = 0.5f + 0.5f * lively)
        }
    }
}

/** The picture's overall colour, made bright enough to stand out on black. */
private fun vivid(art: Bitmap): Color {
    val plain = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(Bitmap.createScaledBitmap(plain, 1, 1, true).getPixel(0, 0), hsv)
    return Color.hsv(hsv[0], if (hsv[1] < 0.12f) hsv[1] else (hsv[1] * 1.3f).coerceIn(0.35f, 0.7f), 0.98f)
}

/** The conversation in miniature, for over other apps. Tap to put it away. */
@Composable
internal fun Talk(talk: Conversation, onDismiss: () -> Unit) = AlwaysDark {
    Box(Modifier.clip(RoundedCornerShape(32.dp)).background(Color.Black).clickable(onClickLabel = "Dismiss", onClick = onDismiss)
        .padding(horizontal = 26.dp, vertical = 16.dp).widthIn(max = 600.dp)) {
        if (talk.phase == Phase.REPLYING) Text(talk.reply, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium, maxLines = 6, overflow = TextOverflow.Ellipsis)
        else Row(Modifier, Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            Ripple(fast = talk.phase == Phase.LISTENING)
            Text(talk.heard.ifEmpty { "Listening" }, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium,
                color = if (talk.heard.isEmpty()) Palette.Quiet else Palette.Ink, maxLines = 3)
        }
    }
}
