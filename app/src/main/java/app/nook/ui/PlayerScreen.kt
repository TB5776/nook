package app.nook.ui

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.unit.TextUnit
import kotlin.math.abs
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.withFrameMillis
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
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

/** How long the cover takes to slide over to make room. */
private const val SLIDE_MS = 280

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
    // 0 with something beside it, 1 with the screen to itself. Lyrics that turn up as the player opens are just
    // there, rather than shoving the cover across; later on it slides, once, on Nook's one curve.
    val alone = remember { Animatable(1f) }
    val opened = remember { SystemClock.uptimeMillis() }
    LaunchedEffect(side == null) {
        val to = if (side == null) 1f else 0f
        if (SystemClock.uptimeMillis() - opened < 1_000) alone.snapTo(to) else alone.animateTo(to, tween(SLIDE_MS, easing = Settle))
    }
    val wide = 396.dp
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    Box(Modifier.fillMaxSize().padding(top = 16.dp)) {
        AnimatedContent(side, Modifier.fillMaxSize().padding(start = wide + 64.dp), label = "side",
            transitionSpec = { fadeIn(tween(240, SLIDE_MS - 80, Settle)) togetherWith fadeOut(tween(140, easing = Settle)) }) { shown ->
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
 * Lyrics, like a sing-along. The line being sung is bright; where each word is timed it lights up word by word as
 * it's sung, otherwise the whole line lights at once. The other lines sit back, dimmer and more blurred the further
 * they are from it, and come sharp while someone scrolls through them. Lines in brackets are the backing vocals, so
 * they're smaller. Tap a line to go to it.
 */
@Composable
private fun ColumnScope.Words(now: NowPlaying, lines: List<LyricLine>, player: Player) {
    val timed = lines.any { it.at != null }
    val at = if (timed) smoothPosition(now) + 250 else 0L
    val current = if (timed) Lyrics.current(lines, at) else -1
    val list = rememberLazyListState()
    // Sharp while a finger is on the list, and for a moment after, so there's time to read and tap.
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) browsing = true else { delay(2_500); browsing = false } }
    LaunchedEffect(lines) { list.scrollToItem(0) }
    LaunchedEffect(current) {
        // Leave it alone while someone's looking through it.
        if (current < 0 || list.isScrollInProgress || browsing) return@LaunchedEffect
        // The line being sung sits near the top, where the first line starts, with what's coming below it.
        list.animateScrollToItem(current)
    }
    LazyColumn(Modifier.weight(1f).fadesAtEdges(), list, contentPadding = PaddingValues(top = 40.dp, bottom = 240.dp), verticalArrangement = Arrangement.spacedBy(if (timed) 4.dp else 12.dp)) {
        itemsIndexed(lines) { i, line ->
            val seek = if (line.at != null && now.canSeek) Modifier.clickable { player.seek(line.at) } else Modifier
            if (!timed) {
                Text(line.text, seek.fillMaxWidth(), color = Color.White, fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 36.sp)
                return@itemsIndexed
            }
            val distance = if (browsing) 0 else abs(i - current)
            Sung(line, lines.getOrNull(i + 1)?.at, at, i == current, distance, seek.fillMaxWidth())
        }
    }
}

private val Unsung = Color.White.copy(alpha = 0.34f)
/** Room around each line for its blur, or its glow, to spread into. */
private val BLUR_ROOM = 12.dp
/** How far the glow around a word being sung spreads. */
private val GLOW = 16.dp

@Composable
private fun Sung(line: LyricLine, next: Long?, at: Long, current: Boolean, distance: Int, modifier: Modifier) {
    val aside = line.text.length > 2 && line.text.startsWith("(") && line.text.endsWith(")")
    // A gap in the singing: three dots that fill in as it goes.
    val shown = line.text.ifEmpty { "\u2022 \u2022 \u2022" }
    val lift by animateFloatAsState(if (current) 1f else 0f, tween(400, easing = Settle), label = "lift")
    // 3 dp for the lines either side, rising to 9 dp three lines away and beyond.
    val blur by animateFloatAsState(if (current || distance == 0) 0f else 1f + 2f * minOf(distance, 4), tween(400, easing = Settle), label = "blur")
    // How many letters have been sung. Each timed word fills from its start to the next word's, letter by letter.
    val sung: Float? = when {
        !current -> null
        line.words.isNotEmpty() -> {
            var letters = 0f
            line.words.forEachIndexed { w, word ->
                val end = line.words.getOrNull(w + 1)?.at ?: line.end ?: (word.at + 600)
                val done = ((at - word.at).toFloat() / (end - word.at).coerceAtLeast(1)).coerceIn(0f, 1f)
                letters += word.text.length * done
            }
            letters
        }
        line.text.isEmpty() -> {
            val start = line.at ?: 0L
            val until = next ?: (start + 6_000)
            shown.length * ((at - start).toFloat() / (until - start).coerceAtLeast(1)).coerceIn(0f, 1f)
        }
        // Only the line is timed, not its words, so it lights all at once.
        else -> null
    }
    val words: CharSequence = if (sung == null) shown else SpannableString(shown).apply {
        // Lit up to here, with a soft edge a couple of letters wide rather than a hard cut.
        shown.indices.forEach { k ->
            val c = lerp(Unsung, Color.White, ((sung + 1f - k) / 2f).coerceIn(0f, 1f))
            setSpan(ForegroundColorSpan(c.toArgb()), k, k + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    // The word being sung glows, most on a held note, and the glow lets go once it's sung.
    val glow: CharSequence? = if (!current || line.words.isEmpty()) null else SpannableString(shown).apply {
        var from = 0
        line.words.forEachIndexed { w, word ->
            val text = word.text.trim()
            val start = shown.indexOf(text, from).takeIf { it >= 0 && text.isNotEmpty() } ?: return@forEachIndexed
            from = start + text.length
            val end = line.words.getOrNull(w + 1)?.at ?: line.end ?: (word.at + 600)
            val held = (end - word.at).coerceAtLeast(1)
            val strength = ((held - 200) / 900f).coerceIn(0.3f, 1f)
            val t = at - word.at
            val shine = when {
                t < 0 -> 0f
                t < held -> (t / minOf(held, 240L).toFloat()).coerceAtMost(1f)
                else -> (1f - (t - held) / 450f).coerceAtLeast(0f)
            } * strength
            if (shine > 0.01f) setSpan(ForegroundColorSpan(Color.White.copy(alpha = shine * 0.7f).toArgb()), start, from, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val colour = when {
        current && sung == null -> lerp(Unsung, Color.White, lift)
        current -> Color.White
        else -> lerp(Unsung, Color.White.copy(alpha = 0.5f), lift)
    }
    LyricText(words, if (aside) 30.sp else 44.sp, if (aside) 38.sp else 52.sp, colour, blur, glow,
        modifier.graphicsLayer { alpha = if (current) 1f else (1f - distance * 0.1f).coerceAtLeast(0.55f) })
}

/**
 * A lyric line drawn with Android's own text engine, so it can be blurred by [blur] dp on Android 11, which has no
 * blur for Compose. Every line is drawn this way, so a line keeps its exact shape as it comes into focus. [glow] is
 * the same words, coloured only where they shine, drawn softly behind them.
 */
@Composable
private fun LyricText(text: CharSequence, size: TextUnit, lineHeight: TextUnit, color: Color, blur: Float, glow: CharSequence?, modifier: Modifier) {
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val typeface = remember(resolver) { resolver.resolve(DisplayFont, FontWeight.SemiBold).value as Typeface }
    val paint = remember(typeface, size, density) {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = with(density) { size.toPx() } }
    }
    val room = with(density) { BLUR_ROOM.toPx() }
    BoxWithConstraints(modifier) {
        val width = (constraints.maxWidth - 2 * room).roundToInt().coerceAtLeast(1)
        val layout = remember(text, width, paint, lineHeight) {
            val step = with(density) { lineHeight.toPx() }
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setIncludePad(false)
                .setLineSpacing(step - paint.fontSpacing, 1f).build()
        }
        val step = with(density) { lineHeight.toPx() }
        val shine = glow?.let {
            StaticLayout.Builder.obtain(it, 0, it.length, paint, width).setIncludePad(false).setLineSpacing(step - paint.fontSpacing, 1f).build()
        }
        val halo = remember(density) { BlurMaskFilter(with(density) { GLOW.toPx() }, BlurMaskFilter.Blur.NORMAL) }
        val blurPx = with(density) { blur.dp.toPx() }
        val mask = remember(blurPx.roundToInt()) { if (blurPx >= 1f) BlurMaskFilter(blurPx.roundToInt().toFloat(), BlurMaskFilter.Blur.NORMAL) else null }
        // Blurred lines are drawn once into a layer of their own, so scrolling only moves that picture along.
        Canvas(Modifier.fillMaxWidth().height(with(density) { (layout.height + 2 * room).toDp() })
            .then(if (mask != null) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier)) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                native.save()
                native.translate(room, room)
                if (shine != null) {
                    paint.color = android.graphics.Color.TRANSPARENT
                    paint.maskFilter = halo
                    // Wider than the gap around the line; this line isn't in a layer of its own, so it's free to spill.
                    shine.draw(native)
                }
                paint.color = color.toArgb()
                paint.maskFilter = mask
                layout.draw(native)
                native.restore()
            }
        }
    }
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
