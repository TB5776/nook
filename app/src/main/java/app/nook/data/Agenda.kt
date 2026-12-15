package app.nook.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

data class Event(val title: String, val begin: Long, val end: Long, val allDay: Boolean)

/** The day's events from whichever calendars are on this device. They never leave it. */
object Agenda {
    fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Null if there's no calendar on the device, or Nook may not look. */
    suspend fun on(day: LocalDate, context: Context): List<Event>? = withContext(Dispatchers.IO) {
        if (!allowed(context)) return@withContext null
        val any = context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID), "${Calendars.VISIBLE} = 1", null, null)?.use { it.count > 0 }
        if (any != true) return@withContext null
        val from = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // All-day events are kept in UTC, so one from the next day can overlap this one by an hour or more.
        val noon = day.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to - 1) }.build()
        context.contentResolver.query(uri, arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY),
            "${Calendars.VISIBLE} = 1 AND ${Instances.SELF_ATTENDEE_STATUS} != ${Attendees.ATTENDEE_STATUS_DECLINED}", null, Instances.BEGIN)?.use { row ->
            buildList { while (row.moveToNext()) add(Event(row.getString(0).orEmpty().ifEmpty { "Busy" }, row.getLong(1), row.getLong(2), row.getInt(3) == 1)) }
                .filter { !it.allDay || noon in it.begin until it.end }.sortedBy { !it.allDay }
        }
    }
}
