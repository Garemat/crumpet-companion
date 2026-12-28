package io.github.garemat.crumpet.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import io.github.garemat.crumpet.MainActivity
import java.io.File
import java.io.RandomAccessFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One time it rings. [key] is the brain's (core/alarms.py) and changes with the time; [at] is epoch millis. */
@Serializable
data class Alarm(
    val key: String, val at: Long, val label: String = "", val why: String = "",
    val timer: Boolean = false,
    val tell: Boolean = false,   // he set it himself, late: say so quietly
    val off: Boolean = false,    // turned off here
    val snoozed: Int = 0,        // times it has been put off
)

/** The phone's own copy of the alarms, and Android's schedule for them. It has to work with the brain off, the app crashed and the
 *  phone restarted but not yet unlocked, so: a plain file in the storage that's readable before that, used by both processes. */
object AlarmStore {
    const val KEY = "crumpet.alarm"
    private const val TAG = "AlarmStore"
    private val json = Json { ignoreUnknownKeys = true }

    fun all(context: Context): List<Alarm> = change(context) { it }

    /** What's coming, for the screen: the next day and a half, or whatever is next after that. */
    fun coming(context: Context, now: Long = System.currentTimeMillis()): List<Alarm> = shown(all(context), now)

    /** The brain's list. Returns what it hadn't sent before, and false in [heard] for one that was turned off here without it knowing. */
    fun replace(context: Context, wire: String): Merge {
        val sent = json.decodeFromString<List<Alarm>>(wire)
        lateinit var merge: Merge
        val before = all(context)
        val after = change(context) { have -> merge = merge(have, sent, System.currentTimeMillis()); merge.now }
        (before.map { it.key } - after.map { it.key }.toSet()).forEach { cancel(context, it) }
        after.forEach { schedule(context, it) }
        return merge
    }

    fun turn(context: Context, key: String, on: Boolean) {
        change(context) { have -> have.map { if (it.key == key) it.copy(off = !on) else it } }.find { it.key == key }?.let { schedule(context, it) }
    }

    /** It's going off, so it's no longer to come. */
    fun take(context: Context, key: String): Alarm? {
        var found: Alarm? = null
        change(context) { have -> found = have.find { it.key == key && !it.off }; have.filter { it.key != key } }
        return found
    }

    fun snooze(context: Context, alarm: Alarm, minutes: Int) {
        val later = alarm.copy(at = System.currentTimeMillis() + minutes * 60_000L, snoozed = alarm.snoozed + 1)
        change(context) { have -> have.filter { it.key != alarm.key } + later }
        schedule(context, later)
    }

    /** The one making a noise now, for the app, which is another process. [longest]: how long one can go on. */
    fun ringing(context: Context, longest: Long = RingService.LONGEST_MS + 60_000L): Alarm? = ringingFile(context).let { file ->
        if (System.currentTimeMillis() - file.lastModified() > longest) null
        else runCatching { json.decodeFromString<Alarm>(file.readText()) }.getOrNull()
    }

    fun nowRinging(context: Context, alarm: Alarm?) {
        val file = ringingFile(context)
        runCatching { if (alarm == null) file.delete() else file.writeText(json.encodeToString(alarm)) }.onFailure { Log.w(TAG, "can't note what's ringing", it) }
    }

    private fun ringingFile(context: Context) = File(context.createDeviceProtectedStorageContext().filesDir, "ringing.json")

    /** Any that were snoozed won't come back. Returns whether there were some. */
    fun forgetSnoozed(context: Context): Boolean {
        var gone = emptyList<Alarm>()
        change(context) { have -> gone = have.filter { it.snoozed > 0 }; have - gone.toSet() }
        gone.forEach { cancel(context, it.key) }
        return gone.isNotEmpty()
    }

    /** After a restart, an update or a changed clock, when Android has forgotten them. Returns any that should have rung meanwhile. */
    fun again(context: Context): List<Alarm> {
        val now = System.currentTimeMillis()
        var missed = emptyList<Alarm>()
        change(context) { have -> missed = have.filter { it.at <= now && !it.off }; have.filter { it.at > now } }.forEach { schedule(context, it) }
        return missed
    }

    private fun schedule(context: Context, alarm: Alarm) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val ring = ring(context, alarm.key)
        if (alarm.off || alarm.at <= System.currentTimeMillis()) return manager.cancel(ring)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.at, open), ring)
    }

    private fun cancel(context: Context, key: String) = context.getSystemService(AlarmManager::class.java).cancel(ring(context, key))

    private fun ring(context: Context, key: String) = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.RING).setData(Uri.fromParts("crumpet", key, null)).putExtra(KEY, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Read, change and write the file as one step: the app and the process that rings both do. */
    @Synchronized
    private fun change(context: Context, how: (List<Alarm>) -> List<Alarm>): List<Alarm> {
        val folder = context.createDeviceProtectedStorageContext().filesDir
        val file = File(folder, "alarms.json")
        return RandomAccessFile(File(folder, "alarms.lock"), "rw").use { lock ->
            lock.channel.lock().use {
                val have = if (!file.exists()) emptyList() else runCatching { json.decodeFromString<List<Alarm>>(file.readText()) }
                    .onFailure { e -> Log.e(TAG, "alarms unreadable", e) }.getOrDefault(emptyList())
                val now = how(have)
                if (now != have) {
                    val next = File(folder, "alarms.new")
                    next.writeText(json.encodeToString(now))
                    check(next.renameTo(file)) { "alarms not saved" }
                }
                now
            }
        }
    }
}

/** [now]: the list to keep. [fresh]: not here before. [unheard]: off here, though the brain still sends it. */
class Merge(val now: List<Alarm>, val fresh: List<Alarm>, val unheard: List<Alarm>)

/** The brain's list wins, except that one turned off here stays off (and can be turned back on), and a snoozed one still comes back. */
fun merge(have: List<Alarm>, sent: List<Alarm>, now: Long): Merge {
    val old = have.associateBy { it.key }
    val keys = sent.map { it.key }.toSet()
    val taken = sent.filter { it.at > now }.map { it.copy(off = old[it.key]?.off == true, snoozed = 0) }
    val kept = have.filter { it.key !in keys && it.at > now && (it.off || it.snoozed > 0) }
    return Merge((taken + kept).sortedBy { it.at }, taken.filter { it.key !in old }, taken.filter { it.off })
}

fun shown(all: List<Alarm>, now: Long): List<Alarm> {
    val coming = all.filter { it.at > now }.sortedBy { it.at }
    return coming.filter { it.at < now + 36 * 3_600_000L }.ifEmpty { coming.take(1) }
}
