package app.nook.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalTime

enum class NightWhen(val label: String) { OFF("Off"), TIMES("Set times"), SUNSET("Sunset to sunrise"), DARK("When the room is dark") }

/** Whether to show the night clock. Switching it by hand lasts until it would next have changed by itself. */
class Night(context: Context, private val settings: Settings, private val weather: WeatherSource) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val light: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
    val sensesLight get() = light != null

    private val state = MutableStateFlow(false)
    val on = state.asStateFlow()
    private var byHand: Boolean? = null
    private var last: Boolean? = null

    private var dark = false
    /** Since when the sensor has disagreed with [dark]. A passing shadow isn't night. */
    private var doubtedAt: Long? = null

    fun run(scope: CoroutineScope) {
        scope.launch {
            settings.values.map { it.night }.distinctUntilChanged().collect {
                byHand = null
                sensors.unregisterListener(this@Night)
                if (it == NightWhen.DARK && light != null) sensors.registerListener(this@Night, light, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        scope.launch { while (true) { refresh(); delay(1_000) } }
    }

    fun set(on: Boolean) { byHand = on; refresh() }

    private fun refresh() {
        val since = doubtedAt
        if (since != null && System.currentTimeMillis() - since > SETTLE_MS) { dark = !dark; doubtedAt = null }
        val p = settings.values.value
        val now = LocalTime.now()
        val auto = when (p.night) {
            NightWhen.OFF -> false
            NightWhen.TIMES -> between(now, p.nightFrom, p.nightTo)
            NightWhen.SUNSET -> weather.weather.value?.let { if (it.sunset != null && it.sunrise != null) between(now, it.sunset, it.sunrise) else !it.isDay } ?: (now.hour !in 7..18)
            NightWhen.DARK -> dark
        }
        if (last != null && auto != last) byHand = null
        last = auto
        state.value = byHand ?: auto
    }

    override fun onSensorChanged(event: SensorEvent) {
        val lux = event.values[0]
        // The gap between the two keeps the screen's own glow from switching it back and forth.
        val changed = if (dark) lux > 12 else lux < 3
        if (!changed) doubtedAt = null else if (doubtedAt == null) doubtedAt = System.currentTimeMillis()
    }
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    companion object {
        private const val SETTLE_MS = 20_000L
        internal fun between(now: LocalTime, from: LocalTime, to: LocalTime) = if (from <= to) now >= from && now < to else now >= from || now < to
    }
}
