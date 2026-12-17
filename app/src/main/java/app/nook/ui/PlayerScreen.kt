package app.nook.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import android.os.Build
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.runtime.withFrameMillis
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.NookApp
import app.nook.R
import app.nook.command.MediaAction
import app.nook.music.LyricLine
import app.nook.music.Lyrics
import app.nook.music.MusicDirector
import app.nook.music.NowPlaying
import app.nook.music.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

private enum class Side(val label: String) { LYRICS("Lyrics"), NEXT("Up next") }

/** What's playing, over its own artwork. Always dark, so the words can be read on any picture. */
@Composable
fun PlayerScreen(app: NookApp, onStations: () -> Unit, onClose: () -> Unit) = AlwaysDark {
    val playing by app.player.now.collectAsState()
    Box(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches()) {
        playing?.art?.let { Backdrop(it) }
        Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 28.dp, bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(playing?.source ?: "Music", Modifier.weight(1f), color = Palette.Quiet, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                GlassButton("Radio stations", onStations)
                playing?.takeIf { !it.isRadio }?.let { GlassButton("Open in ${it.source}") { app.player.openSource() } }
                GlassButton("Close", onClose)
            }
            val now = playing
            if (now == null) Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("Nothing is playing. Try “Hey Nook, play some jazz”, or “play Capital FM”.", color = Palette.Quiet, fontSize = 24.sp)
            } else Loaded(now, app.player)
        }
    }
}

@Composable
private fun Loaded(now: NowPlaying, player: Player) {
    val lyrics by produceState<List<LyricLine>?>(null, now.track, now.duration / 1000) {
        value = null
        value = if (now.live) emptyList() else try { Lyrics.find(now.title, now.artist, now.duration) } catch (_: IOException) { emptyList() }
    }
    val sides = listOfNotNull(Side.LYRICS.takeIf { !lyrics.isNullOrEmpty() }, Side.NEXT.takeIf { now.upNext.isNotEmpty() })
    var wanted by remember { mutableStateOf(Side.LYRICS) }
    var hidden by remember { mutableStateOf(false) }
    val side = if (hidden) null else wanted.takeIf { it in sides } ?: sides.firstOrNull()
    // 0 with something beside it, 1 with the screen to itself.
    val alone = animateFloatAsState(if (side == null) 1f else 0f, spring(Spring.DampingRatioNoBouncy, 260f), label = "alone")
    val wide = 396.dp
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    Box(Modifier.fillMaxSize().padding(top = 16.dp)) {
        AnimatedContent(side, Modifier.fillMaxSize().padding(start = wide + 64.dp), label = "side",
            transitionSpec = { fadeIn(tween(260, 90, Settle)) togetherWith fadeOut(tween(140, easing = Settle)) }) { shown ->
            Column(Modifier.fillMaxSize().padding(top = 84.dp)) {
                when (shown) {
                    Side.LYRICS -> Words(now, lyrics.orEmpty(), player)
                    Side.NEXT -> Queue(now, player)
                    null -> Unit
                }
            }
        }
        Column(Modifier.width(wide).fillMaxHeight().layout { part, limits ->
            val placed = part.measure(limits)
            // Takes up only its own width, wherever it has slid to.
            layout(placed.width, placed.height) { placed.place((((screenWidth - 96.dp - wide) / 2).toPx() * alone.value).roundToInt(), 0) }
        }, Arrangement.Center) {
            // Gives way when the title needs two lines.
            Cover(now.art, Modifier.weight(1f, fill = false).aspectRatio(1f).clip(RoundedCornerShape(24.dp)))
            Spacer(Modifier.height(20.dp))
            Text(now.title, fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 38.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (now.byline.isNotEmpty()) Text(now.byline, Modifier.padding(top = 2.dp), color = Palette.Quiet, fontSize = 22.sp, lineHeight = 28.sp, maxLines = if (now.live) 2 else 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            if (now.live) Text(if (now.loading) "Connecting" else if (now.playing) "Live" else "Paused", color = Palette.Accent, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            else if (now.duration > 0) Progress(now, player)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), Alignment.Center) { Transport(now, player, 84) }
        }
        // Stays put whether or not its list is out, so the same tap brings it back.
        if (sides.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd)) {
            Choices(sides, side, { it.label }, height = 68.dp) { if (it == side) hidden = true else { wanted = it; hidden = false } }
        }
    }
}

@Composable
private fun GlassButton(label: String, onClick: () -> Unit) = Button(onClick, Modifier.height(56.dp),
    colors = ButtonDefaults.buttonColors(Color.White.copy(alpha = 0.14f), Color.White)) { Text(label, fontSize = 18.sp) }

@Composable
internal fun Transport(now: NowPlaying, player: Player, size: Int) = Row(Modifier, Arrangement.spacedBy((size / 5).dp), Alignment.CenterVertically) {
    if (now.canSkip) IconButton({ player.control(MediaAction.PREVIOUS) }, Modifier.size((size * 0.8f).dp)) {
        Icon(painterResource(R.drawable.ic_previous), "Previous", Modifier.size((size * 0.42f).dp))
    }
    val on = now.playing || now.loading
    FilledIconButton({ player.control(if (on) MediaAction.PAUSE else MediaAction.PLAY) }, Modifier.size(size.dp)) {
        Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play), if (on) "Pause" else "Play", Modifier.size((size / 2).dp))
    }
    if (now.canSkip) IconButton({ player.control(MediaAction.NEXT) }, Modifier.size((size * 0.8f).dp)) {
        Icon(painterResource(R.drawable.ic_next), "Next", Modifier.size((size * 0.42f).dp))
    }
}

@Composable
internal fun Cover(art: Bitmap?, modifier: Modifier) = Box(modifier.background(Palette.Raised), Alignment.Center) {
    if (art != null) Image(remember(art) { art.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
    else Icon(painterResource(R.drawable.ic_music), null, Modifier.fillMaxSize(0.4f), tint = Palette.Quiet)
}

/** The artwork, blurred until it's only colour. Android 11 has no blur of its own, so shrink it and stretch it back. */
@Composable
private fun Backdrop(art: Bitmap) {
    val soft by produceState<Bitmap?>(null, art) {
        value = withContext(Dispatchers.Default) {
            val plain = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
            var b = Bitmap.createScaledBitmap(plain, 6, 4, true)
            for (w in listOf(12, 24, 48, 96, 192)) b = Bitmap.createScaledBitmap(b, w, w * 2 / 3, true)
            b
        }
    }
    Crossfade(soft, animationSpec = tween(700, easing = Settle), label = "backdrop") { picture ->
        if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.32f), Color.Black.copy(alpha = 0.64f)))))
}

/** Where the track has got to, refreshed often enough for the lyrics to land on time. */
@Composable
private fun position(now: NowPlaying): Long {
    val latest by rememberUpdatedState(now)
    return produceState(now.position(), now.track, now.playing) {
        while (true) { value = latest.position(); delay(200) }
    }.value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Progress(now: NowPlaying, player: Player) = Column {
    val shown = Scrubber(now, player, Modifier.fillMaxWidth().height(40.dp), 6)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(clock(shown), color = Palette.Quiet, fontSize = 16.sp)
        Text(clock(now.duration), color = Palette.Quiet, fontSize = 16.sp)
    }
}

/** On one line, with what's left rather than the length. */
@Composable
internal fun ProgressLine(now: NowPlaying, player: Player, onTouch: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    var shown by remember { mutableLongStateOf(0L) }
    val style = androidx.compose.ui.text.TextStyle(fontFamily = TextFont, fontFeatureSettings = "tnum")
    Text(clock(shown), color = Palette.Quiet, fontSize = 16.sp, style = style)
    val at = Scrubber(now, player, Modifier.weight(1f).height(40.dp), 10, thumb = false, onTouch)
    SideEffect { shown = at }
    Text("-" + clock(now.duration - shown), color = Palette.Quiet, fontSize = 16.sp, style = style)
}

/** Returns where it has got to, or where it's being dragged to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Scrubber(now: NowPlaying, player: Player, modifier: Modifier, height: Int, thumb: Boolean = true, onTouch: () -> Unit = {}): Long {
    val at = position(now)
    var dragging by remember(now.track) { mutableStateOf<Float?>(null) }
    val shown = dragging ?: (at.toFloat() / now.duration).coerceIn(0f, 1f)
    Slider(shown, { dragging = it; onTouch() }, modifier.semantics { contentDescription = "Position in the track" }, enabled = now.canSeek,
        onValueChangeFinished = { dragging?.let { player.seek((it * now.duration).toLong()) }; dragging = null },
        thumb = { if (now.canSeek && thumb) Box(Modifier.size(20.dp).background(Color.White, CircleShape)) },
        track = {
            Box(Modifier.fillMaxWidth().height(height.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                Box(Modifier.fillMaxWidth(it.value).fillMaxHeight().background(Color.White))
            }
        })
    return (shown * now.duration).toLong()
}

private fun clock(ms: Long) = (ms / 1000).let { s -> if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

/** Where the track has got to, every frame while it plays, so a line can light up word by word. */
@Composable
private fun smoothPosition(now: NowPlaying): Long {
    val latest by rememberUpdatedState(now)
    return produceState(now.position(), now.track, now.playing) {
        while (true) {
            if (latest.playing) withFrameMillis { } else delay(200)
            value = latest.position()
        }
    }.value
}

/**
 * Lyrics, like a sing-along: the line being sung lights up word by word, the rest sit back, dimmer and softer the
 * further away they are. Lines in brackets are the backing vocals, so they're smaller. Tap a line to go to it.
 */
@Composable
private fun ColumnScope.Words(now: NowPlaying, lines: List<LyricLine>, player: Player) {
    val timed = lines.any { it.at != null }
    val at = if (timed) smoothPosition(now) + 250 else 0L
    val current = if (timed) Lyrics.current(lines, at) else -1
    val list = rememberLazyListState()
    LaunchedEffect(lines) { list.scrollToItem(0) }
    LaunchedEffect(current) {
        // Leave it alone while a finger is on it.
        if (current < 0 || list.isScrollInProgress) return@LaunchedEffect
        val info = list.layoutInfo
        val height = info.viewportEndOffset - info.viewportStartOffset
        list.animateScrollToItem(current, -(height * 0.24f).roundToInt())
    }
    LazyColumn(Modifier.weight(1f).fadesAtEdges(), list, contentPadding = PaddingValues(top = 40.dp, bottom = 240.dp), verticalArrangement = Arrangement.spacedBy(if (timed) 28.dp else 12.dp)) {
        itemsIndexed(lines) { i, line ->
            val seek = if (line.at != null && now.canSeek) Modifier.clickable { player.seek(line.at) } else Modifier
            if (!timed) {
                Text(line.text, seek.fillMaxWidth(), color = Color.White, fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 36.sp)
                return@itemsIndexed
            }
            val start = line.at ?: 0L
            // Sung across the time to the next line, but no slower than people sing, so a pause after it stays a pause.
            val next = lines.getOrNull(i + 1)?.at ?: (start + 6_000)
            val span = minOf(next - start, maxOf(1_500L, line.text.length * 110L)).coerceAtLeast(1)
            val sung = when {
                i < current -> 1f
                i > current -> 0f
                else -> ((at - start).toFloat() / span).coerceIn(0f, 1f)
            }
            Sung(line.text, i == current, sung, kotlin.math.abs(i - current), seek.fillMaxWidth())
        }
        item { Text("Lyrics from LRCLIB", Modifier.padding(top = 24.dp), color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp) }
    }
}

private val Unsung = Color.White.copy(alpha = 0.34f)

@Composable
private fun Sung(text: String, current: Boolean, sung: Float, distance: Int, modifier: Modifier) {
    val aside = text.length > 2 && text.startsWith("(") && text.endsWith(")")
    // A gap in the singing: three dots that fill in as it goes.
    val shown = text.ifEmpty { "\u2022 \u2022 \u2022" }
    val lift by animateFloatAsState(if (current) 1f else 0f, tween(400, easing = Settle), label = "lift")
    val words = if (!current) AnnotatedString(shown) else buildAnnotatedString {
        // Lit up to here, with a soft edge a few letters wide rather than a hard cut.
        val lit = sung * (shown.length + 3)
        shown.forEachIndexed { k, c -> withStyle(SpanStyle(color = lerp(Unsung, Color.White, ((lit - k) / 3f).coerceIn(0f, 1f)))) { append(c) } }
    }
    Text(
        words, modifier
            .graphicsLayer { alpha = if (current) 1f else (1f - distance * 0.12f).coerceAtLeast(0.5f) }
            .then(if (current || Build.VERSION.SDK_INT < 31) Modifier else Modifier.blur((minOf(distance, 4) * 1.5f).dp)),
        color = if (current) Color.White else lerp(Unsung, Color.White.copy(alpha = 0.5f), lift),
        fontFamily = DisplayFont, fontWeight = FontWeight.SemiBold,
        fontSize = if (aside) 30.sp else 44.sp, lineHeight = if (aside) 38.sp else 52.sp,
    )
}

private fun Modifier.fadesAtEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.82f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

@Composable
private fun ColumnScope.Queue(now: NowPlaying, player: Player) = LazyColumn(Modifier.weight(1f).fadesAtEdges(), contentPadding = PaddingValues(top = 32.dp, bottom = 100.dp)) {
    items(now.upNext, key = { it.id }) { track ->
        val art by produceState(track.art, track.art, track.artAddress) { value = track.art ?: track.artAddress?.let { player.thumbnail(it) } }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { player.playQueued(track.id) }.padding(12.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Cover(art, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
            Column {
                Text(track.title, fontSize = 22.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (track.byline.isNotEmpty()) Text(track.byline, color = Palette.Quiet, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Numbered, so "play number three" works as well as a tap. */
@Composable
fun StationsScreen(app: NookApp, onPlaying: () -> Unit, onClose: () -> Unit) {
    val stations by app.stations.collectAsState()
    val director = remember { MusicDirector(app) }
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var trying by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (app.stations.value.isEmpty()) { note = "Looking for stations near you"; note = director.nearby().takeIf { app.stations.value.isEmpty() } } }
    Column(Modifier.fillMaxSize().background(Palette.Ground).blocksTouches().padding(start = 40.dp, end = 40.dp, top = 36.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            PanelTitle("Stations near you")
            Button(onClose, Modifier.height(56.dp)) { Text("Done", fontSize = 18.sp) }
        }
        Text(note ?: "Tap one, or say “Hey Nook, play number three”. You can ask for any other station by name.", Modifier.padding(top = 4.dp), color = Palette.Quiet, fontSize = 18.sp)
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(vertical = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(stations, key = { _, it -> it.url }) { i, station ->
                Row(Modifier.height(100.dp).clip(RoundedCornerShape(24.dp)).background(Palette.Raised).clickable(enabled = trying == null) {
                    trying = station.url
                    note = null
                    scope.launch {
                        if (director.tune(station)) onPlaying() else note = "${station.name} isn’t streaming right now."
                        trying = null
                    }
                }.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.widthIn(min = 28.dp), color = Palette.Accent, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                    Column {
                        Text(station.name, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val about = if (trying == station.url) "Connecting" else station.about
                        if (about.isNotEmpty()) Text(about, color = Palette.Quiet, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
