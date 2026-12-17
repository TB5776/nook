@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.nook.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import app.nook.R

/** "Variables" is the only typeface in Nook. It is one variable font: weight 100–900, optical size 14–32. */
private fun variables(opticalSize: Float) = FontFamily(
    listOf(200, 300, 400, 500, 600, 700, 800).map { weight ->
        Font(
            R.font.variables, FontWeight(weight),
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight),
                FontVariation.Setting("opsz", opticalSize),
            ),
        )
    },
)

val TextFont = variables(14f)
/** The tighter cut drawn for large sizes. */
val DisplayFont = variables(32f)

/** Nook's colours. Use [Palette] to get the ones for the current theme. */
@Immutable
data class Colors(
    val dark: Boolean,
    val Ground: Color,
    val Raised: Color,
    val Line: Color,
    val Ink: Color,
    val Quiet: Color,
    val Accent: Color,
    val OnAccent: Color,
)

// Warm neutrals, like the cream and black of an old kitchen radio. The one accent is the orange of the robot's dial:
// a deeper shade on light, so it holds up as text.
private val Light = Colors(
    dark = false, Ground = Color(0xFFF7F4EE), Raised = Color(0xFFECE6DB), Line = Color(0xFFD3CABC),
    Ink = Color(0xFF1F1B16), Quiet = Color(0xFF5E554A), Accent = Color(0xFFB94A16), OnAccent = Color(0xFFFFFFFF),
)
private val Dark = Colors(
    dark = true, Ground = Color(0xFF141311), Raised = Color(0xFF23211E), Line = Color(0xFF3B3732),
    Ink = Color(0xFFEFE9DE), Quiet = Color(0xFFAAA398), Accent = Color(0xFFE8622C), OnAccent = Color(0xFF1A120D),
)
private val LocalColors = staticCompositionLocalOf { Dark }

val Palette: Colors
    @Composable @ReadOnlyComposable get() = LocalColors.current

/** For the black pill, which looks the same in both themes. */
@Composable
fun AlwaysDark(content: @Composable () -> Unit) = NookTheme(dark = true, content = content)

/** Nook's whole UI is drawn for the Echo Show 8's short side (800dp). On a smaller screen, like a phone, everything
 * is scaled down to keep the same proportions instead of overflowing. Marked so nested themes don't scale twice. */
private val LocalScaled = staticCompositionLocalOf { false }

/** The design's short side, in dp. A screen whose short side matches this is drawn at full size. */
private const val DESIGN_SHORT = 800f

/** The range of the size slider in Settings, as a multiplier on the automatic fit. */
val UI_SCALES = 0.7f..1.4f

/** [uiScale] is the user's size slider. Only the outermost theme of a window uses it; nested ones inherit the result. */
@Composable
fun NookTheme(dark: Boolean, uiScale: Float = 1f, content: @Composable () -> Unit) {
    if (LocalScaled.current) return Themed(dark, content)
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val fit = (minOf(config.screenWidthDp, config.screenHeightDp) / DESIGN_SHORT).coerceAtMost(1f)
    val scale = (fit * uiScale).coerceIn(0.35f, 1.3f)
    CompositionLocalProvider(
        LocalDensity provides Density(density.density * scale, density.fontScale),
        LocalScaled provides true,
    ) { Themed(dark, content) }
}

@Composable
private fun Themed(dark: Boolean, content: @Composable () -> Unit) {
    val ours = if (dark) Dark else Light
    val base = Typography()
    fun TextStyle.ours(font: FontFamily = TextFont) = copy(fontFamily = font, letterSpacing = 0.em)
    val type = Typography(
        displayLarge = base.displayLarge.ours(DisplayFont), displayMedium = base.displayMedium.ours(DisplayFont),
        displaySmall = base.displaySmall.ours(DisplayFont), headlineLarge = base.headlineLarge.ours(DisplayFont),
        headlineMedium = base.headlineMedium.ours(DisplayFont), headlineSmall = base.headlineSmall.ours(DisplayFont),
        titleLarge = base.titleLarge.ours(), titleMedium = base.titleMedium.ours(), titleSmall = base.titleSmall.ours(),
        bodyLarge = base.bodyLarge.ours(), bodyMedium = base.bodyMedium.ours(), bodySmall = base.bodySmall.ours(),
        labelLarge = base.labelLarge.ours(), labelMedium = base.labelMedium.ours(), labelSmall = base.labelSmall.ours(),
    )
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    val colors = scheme.copy(
        primary = ours.Accent, onPrimary = ours.OnAccent, background = ours.Ground, onBackground = ours.Ink,
        surface = ours.Ground, onSurface = ours.Ink, onSurfaceVariant = ours.Quiet, outline = ours.Line,
        secondaryContainer = ours.Raised, onSecondaryContainer = ours.Ink, surfaceContainerHighest = ours.Raised,
    )
    MaterialTheme(colorScheme = colors, typography = type) {
        CompositionLocalProvider(LocalColors provides ours, LocalTextStyle provides type.bodyLarge, LocalContentColor provides ours.Ink, content = content)
    }
}

/** Text sized to the screen rather than the system font setting, for clock faces read across a room. */
@Composable
fun Dp.asText(): TextUnit = with(LocalDensity.current) { toSp() }

/** Large digits: tabular so the layout doesn't jump each minute, with no slack above or below. */
@Composable
fun clockStyle(size: Dp, weight: Int, color: Color) = TextStyle(
    fontFamily = DisplayFont, fontWeight = FontWeight(weight), fontSize = size.asText(), color = color,
    fontFeatureSettings = "tnum", letterSpacing = (-0.03).em, lineHeight = 1.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
