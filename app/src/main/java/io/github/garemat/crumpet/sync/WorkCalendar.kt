package io.github.garemat.crumpet.sync

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.data.BusyBody
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import java.time.Instant

/** A calendar another app keeps on this phone, like the one Outlook syncs. */
data class PhoneCalendar(val id: Long, val name: String, val account: String)

/** When the user is busy at work, for Crumpet to plan round. Only the times: titles, people, places and notes aren't asked of Android, so they
 *  can't be sent by mistake. One calendar, the one they picked, and nothing until they pick it. */
object WorkCalendar {
    const val DAYS = 14
    const val PERMISSION = Manifest.permission.READ_CALENDAR
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    data class Entry(val start: Long, val end: Long, val allDay: Boolean, val availability: Int, val status: Int, val answer: Int)

    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun calendars(context: Context): List<PhoneCalendar> {
        if (!allowed(context)) return emptyList()
        val out = mutableListOf<PhoneCalendar>()
        context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME), null, null, null)?.use {
            while (it.moveToNext()) out += PhoneCalendar(it.getLong(0), it.getString(1).orEmpty().ifBlank { "Calendar" }, it.getString(2).orEmpty())
        }
        return out
    }

    /** From now on, or null if that calendar can't be read any more. */
    fun read(context: Context, calendar: Long, now: Long = System.currentTimeMillis()): List<LongRange>? {
        if (calendars(context).none { it.id == calendar }) return null
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + DAYS * DAY_MS) }.build()
        val columns = arrayOf(Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.AVAILABILITY, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS)
        val found = mutableListOf<Entry>()
        val rows = context.contentResolver.query(uri, columns, "${Instances.CALENDAR_ID} = ?", arrayOf("$calendar"), null) ?: return null
        rows.use {
            while (it.moveToNext()) found += Entry(it.getLong(0), it.getLong(1), it.getInt(2) == 1, it.getInt(3), if (it.isNull(4)) -1 else it.getInt(4), it.getInt(5))
        }
        return busy(found)
    }

    /** Not what's marked free, called off or turned down, nor all day (leave, a birthday). What runs together is one stretch. */
    fun busy(entries: List<Entry>): List<LongRange> {
        val out = mutableListOf<LongRange>()
        entries.filter {
            !it.allDay && it.end > it.start && it.availability != Instances.AVAILABILITY_FREE &&
                it.status != Instances.STATUS_CANCELED && it.answer != 2 // Attendees.ATTENDEE_STATUS_DECLINED
        }.sortedBy { it.start }.forEach { e ->
            val last = out.lastOrNull()
            if (last != null && e.start <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, e.end) else out += e.start..e.end
        }
        return out
    }

    /** Tell the brain. How many stretches it was told of, or null if there's no calendar to tell it about. Throws if the brain can't be reached. */
    suspend fun send(context: Context): Int? {
        val prefs = Prefs(context)
        val (base, token, _) = prefs.config()
        val calendar = prefs.workCalendar() ?: return null
        if (base.isBlank() || token.isBlank()) return null
        val busy = read(context, calendar) ?: return null
        Net.busy(base, token, BusyBody(DAYS, busy.map { listOf("${Instant.ofEpochMilli(it.first)}", "${Instant.ofEpochMilli(it.last)}") }))
        return busy.size
    }

    /** Pick one, or null to stop: the brain then forgets what it was told. That has to get there, so it's tried first. */
    suspend fun choose(context: Context, calendar: Long?) {
        val prefs = Prefs(context)
        val (base, token, _) = prefs.config()
        if (calendar == null) Net.busy(base, token, BusyBody(0, emptyList()))
        prefs.setWorkCalendar(calendar)
    }
}
