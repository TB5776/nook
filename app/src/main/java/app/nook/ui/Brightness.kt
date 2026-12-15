package app.nook.ui

import android.content.Context
import android.provider.Settings.System as DeviceSettings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import app.nook.NookApp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Never fully off, or the slider couldn't be found again to turn it back up. */
private const val DIMMEST = 4f / 255

/** Eyes notice changes at the dim end far more, so the slider's position is the square root of the light level. */
internal fun toLevel(slider: Float) = (slider * slider).coerceIn(DIMMEST, 1f)
internal fun toSlider(level: Float) = sqrt(level.coerceIn(0f, 1f))

/** Changes the whole device if Android allows it, otherwise just Nook's own screen. */
@Composable
internal fun rememberBrightness(app: NookApp): Pair<Float, (Float) -> Unit> {
    val context = LocalContext.current
    val prefs by app.settings.values.collectAsState()
    var at by remember {
        mutableFloatStateOf(prefs.brightness?.takeIf { !DeviceSettings.canWrite(context) } ?: toSlider(deviceLevel(context)))
    }
    return at to { v ->
        at = v
        if (DeviceSettings.canWrite(context)) {
            if (prefs.brightness != null) app.settings.change { it.copy(brightness = null) }
            val resolver = context.contentResolver
            DeviceSettings.putInt(resolver, DeviceSettings.SCREEN_BRIGHTNESS_MODE, DeviceSettings.SCREEN_BRIGHTNESS_MODE_MANUAL)
            DeviceSettings.putInt(resolver, DeviceSettings.SCREEN_BRIGHTNESS, (toLevel(v) * 255).roundToInt())
        } else app.settings.change { it.copy(brightness = v) }
    }
}

private fun deviceLevel(context: Context) = DeviceSettings.getInt(context.contentResolver, DeviceSettings.SCREEN_BRIGHTNESS, 128) / 255f
