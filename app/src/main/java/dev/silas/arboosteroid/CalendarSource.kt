package dev.silas.arboosteroid

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

data class CalEvent(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val color: Int)

/** Reads upcoming events from all calendars synced on the phone (Google, DAVx⁵/CalDAV, Exchange…). */
object CalendarSource {
    fun hasPermission(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun upcoming(context: Context, days: Int = 2, limit: Int = 8): List<CalEvent> {
        if (!hasPermission(context)) return emptyList()
        val now = System.currentTimeMillis()
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val until = startOfToday + days * 24L * 60 * 60 * 1000
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, startOfToday)
            ContentUris.appendId(it, until)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
        )
        val events = mutableListOf<CalEvent>()
        runCatching {
            context.contentResolver.query(
                uri, projection,
                "${CalendarContract.Instances.VISIBLE} = 1", null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val allDay = c.getInt(3) == 1
                    var begin = c.getLong(1)
                    var end = c.getLong(2)
                    if (allDay) {
                        // All-day events are stored in UTC midnight; shift to local midnight.
                        val offset = TimeZone.getDefault().getOffset(begin)
                        begin -= offset
                        end -= offset
                    }
                    if (end <= now) continue // already over
                    events += CalEvent(c.getString(0) ?: "(No title)", begin, end, allDay, c.getInt(4))
                }
            }
        }
        return events.sortedWith(compareBy({ !it.allDay }, { it.begin })).sortedBy { dayIndex(it.begin, startOfToday) }.take(limit)
    }

    /** All visible events overlapping [from, to), for the month view. */
    fun range(context: Context, from: Long, to: Long, limit: Int = 600): List<CalEvent> {
        if (!hasPermission(context)) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
        )
        val events = mutableListOf<CalEvent>()
        runCatching {
            context.contentResolver.query(
                uri, projection, "${CalendarContract.Instances.VISIBLE} = 1", null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext() && events.size < limit) {
                    val allDay = c.getInt(3) == 1
                    var begin = c.getLong(1)
                    var end = c.getLong(2)
                    if (allDay) {
                        val offset = TimeZone.getDefault().getOffset(begin)
                        begin -= offset
                        end -= offset
                    }
                    events += CalEvent(c.getString(0) ?: "(No title)", begin, end, allDay, c.getInt(4))
                }
            }
        }
        return events
    }

    fun dayIndex(time: Long, startOfToday: Long) = ((time - startOfToday).coerceAtLeast(0) / (24L * 60 * 60 * 1000)).toInt()

    fun timeLabel(event: CalEvent): String {
        if (event.allDay) return "All day"
        val f = DateFormat.getTimeInstance(DateFormat.SHORT)
        return "${f.format(Date(event.begin))} – ${f.format(Date(event.end))}"
    }
}
