package app.nook.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import app.nook.MainActivity
import app.nook.NookApp
import app.nook.voice.NookService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Kept as a time on the clock rather than a moment, so it stays at seven when the clocks change. */
data class Alarm(
    val id: Long = 0,
    val time: LocalTime,
    /** Empty for one that only goes off once, and is then gone. */
    val days: Set<DayOfWeek> = emptySet(),
    val label: String = "",
    val on: Boolean = true,
    val sunrise: Boolean = true,
    /** It next goes off the first time its turn comes after this moment. */
    val after: Long = 0,
    val ringingSince: Long? = null,
    val snoozedUntil: Long? = null,
) {
    val ringing get() = ringingSince != null

    /** When it next goes off, or null if it's switched off. */
    fun next(zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!on) return null
        snoozedUntil?.let { return it }
        val from = Instant.ofEpochMilli(after).atZone(zone)
        return (0L..7).asSequence().map { from.toLocalDate().plusDays(it) }
            .filter { days.isEmpty() || it.dayOfWeek in days }
            .map { it.atTime(time).atZone(zone).toInstant().toEpochMilli() }.first { it > after }
    }

    /** When the screen starts to brighten, if it does. A nap, or an alarm only just set, isn't worth a sunrise. */
    fun dawn(minutes: Int, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!sunrise || minutes == 0 || ringing || snoozedUntil != null || time.hour !in 4..10) return null
        return next(zone)?.let { it - minutes * 60_000L }?.takeIf { it >= after }
    }

    /** Done with for this time round. Null once there's nothing left of it. */
    fun finished(now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        if (days.isEmpty()) null else copy(after = maxOf(now, next(zone) ?: now), ringingSince = null, snoozedUntil = null)

    companion object {
        /** Goes off once, at [at]. */
        fun once(at: LocalDateTime, label: String, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
            Alarm(time = at.toLocalTime(), label = label, after = maxOf(now, at.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli() - 1))
    }
}

/** Saves every change straight away. Main thread only. */
class Alarms(private val context: Context) {
    private val store = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val all = state.asStateFlow()

    fun ringing() = all.value.filter { it.ringing }
    fun next() = all.value.filter { it.on && !it.ringing }.minByOrNull { it.next()!! }

    /** Adds it, or replaces the one with the same id. Switches on one that's already there rather than adding a twin. */
    fun save(alarm: Alarm): Alarm {
        val twin = state.value.firstOrNull { it.id != alarm.id && it.time == alarm.time && it.days == alarm.days && (!it.on || it.next() == alarm.next()) }
        val id = if (alarm.id != 0L) alarm.id else twin?.id ?: ((state.value.maxOfOrNull { it.id } ?: 0) + 1)
        val saved = alarm.copy(id = id)
        write(state.value.filter { it.id != id && it.id != twin?.id } + saved)
        return saved
    }

    fun delete(ids: Collection<Long>) = write(state.value.filter { it.id !in ids })
    fun switch(ids: Collection<Long>, on: Boolean, now: Long) =
        write(state.value.map { if (it.id in ids) it.copy(on = on, after = now, ringingSince = null, snoozedUntil = null) else it })
    fun finish(ids: Collection<Long>, now: Long) = write(state.value.mapNotNull { if (it.id in ids) it.finished(now) else it })
    fun snooze(ids: Collection<Long>, until: Long) =
        write(state.value.map { if (it.id in ids) it.copy(ringingSince = null, snoozedUntil = until) else it })

    /** Starts any that are due, and gives up on those nobody has answered or that were missed while the power was off. Returns whether any started. */
    fun ringDue(now: Long): Boolean {
        val given = state.value.filter { (it.ringingSince ?: it.next() ?: now) < now - LIMIT_MS }.map { it.id }
        if (given.isNotEmpty()) finish(given, now)
        val due = state.value.filter { !it.ringing && (it.next() ?: Long.MAX_VALUE) <= now }.map { it.id }
        if (due.isNotEmpty()) write(state.value.map { if (it.id in due) it.copy(ringingSince = now, snoozedUntil = null) else it })
        return due.isNotEmpty()
    }

    /** Nook watches the clock itself. This is for when Android has shut it down. */
    fun arm() {
        val manager = context.getSystemService(AlarmManager::class.java)
        val ring = PendingIntent.getBroadcast(context, 0, Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.RING), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val at = next()?.next() ?: return manager.cancel(ring)
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, open), ring)
    }

    private fun write(alarms: List<Alarm>) {
        state.value = alarms.sortedWith(compareBy({ it.time }, { it.id }))
        store.edit { putString("alarms", text(state.value)) }
        arm()
    }

    private fun read(): List<Alarm> = try { parse(store.getString("alarms", null) ?: "[]") } catch (_: JSONException) { emptyList() } catch (_: DateTimeException) { emptyList() }

    companion object {
        const val LIMIT_MS = 30 * 60_000L

        internal fun text(alarms: List<Alarm>): String = JSONArray(alarms.map { a ->
            JSONObject().put("id", a.id).put("time", a.time.toString()).put("days", JSONArray(a.days.map { it.value })).put("label", a.label)
                .put("on", a.on).put("sunrise", a.sunrise).put("after", a.after).putOpt("ringingSince", a.ringingSince).putOpt("snoozedUntil", a.snoozedUntil)
        }).toString()

        internal fun parse(text: String): List<Alarm> = JSONArray(text).let { all ->
            (0 until all.length()).map(all::getJSONObject).map { a ->
                val days = a.getJSONArray("days")
                fun moment(name: String) = if (a.has(name)) a.getLong(name) else null
                Alarm(a.getLong("id"), LocalTime.parse(a.getString("time")), (0 until days.length()).map { DayOfWeek.of(days.getInt(it)) }.toSet(), a.getString("label"),
                    a.getBoolean("on"), a.getBoolean("sunrise"), a.getLong("after"), moment("ringingSince"), moment("snoozedUntil"))
            }
        }
    }
}

/** Wakes Nook for an alarm, and sets the next one again after a restart, an update or a change of clock. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as NookApp).alarms.arm()
        if (intent.action == RING) NookService.start(context)
    }

    companion object { const val RING = "app.nook.RING" }
}
