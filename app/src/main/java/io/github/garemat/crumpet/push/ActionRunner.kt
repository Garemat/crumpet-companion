package io.github.garemat.crumpet.push

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Process
import android.view.KeyEvent
import io.github.garemat.crumpet.assist.CrumpetSession
import io.github.garemat.crumpet.assist.LockFace
import io.github.garemat.crumpet.alarm.AlarmNotes
import io.github.garemat.crumpet.alarm.AlarmStore
import io.github.garemat.crumpet.alarm.RingService
import io.github.garemat.crumpet.data.InFrame
import io.github.garemat.crumpet.net.Net
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Ran { Yes, No, OnceUnlocked }

/** The device-action verb table — the AUTHORITATIVE allowlist (car-mode.md threat model).
 *  The brain only ever sends a verb + plain strings; every URI/intent is built HERE, and
 *  unknown verbs are refused. The brain reads untrusted content, so keep this table
 *  boring — each new verb re-runs the threat paragraph in the design doc. */
object ActionRunner {

    /** Returns whether the action actually ran — the honest bit the ack carries.
     *  Suspend because wake_spotify waits on an async service bind; the sync verbs
     *  are unaffected. */
    suspend fun run(context: Context, frame: InFrame): Ran = when (frame.verb) {
        "navigate" -> navigate(context, frame.query.orEmpty())
        "open_app" -> openApp(context, frame.query.orEmpty())
        else -> if (does(context, frame)) Ran.Yes else Ran.No
    }

    private suspend fun does(context: Context, frame: InFrame): Boolean = when (frame.verb) {
        "media" -> media(context, frame.control.orEmpty())
        // Zero-payload by design: binds Spotify's App Remote service so its process wakes
        // and registers as a Connect device, then disconnects. No data, no UI, no launch.
        "wake_spotify" -> SpotifyWake.wake(context)
        "alarms" -> alarms(context, frame.query.orEmpty())
        "alarm_stop" -> stopAlarm(context)
        "volume" -> volume(context, frame.control.orEmpty(), frame.query?.toIntOrNull())
        "torch" -> onOff(frame.control)?.let { torch(context, it) } ?: false
        "quiet" -> onOff(frame.control)?.let { quiet(context, it) } ?: false
        else -> false  // not in the table — refused, acked ok=false
    }

    /** Now, or if he's on a locked phone, once it has been unlocked: he asks for that himself. Never under the lock, where it can't be seen. */
    private suspend fun onScreen(ctx: Context, start: () -> Boolean): Ran = withContext(Dispatchers.Main) {
        when {
            !ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> if (appVisible(ctx) && start()) Ran.Yes else Ran.No
            LockFace.unlock { start() } -> Ran.OnceUnlocked
            else -> Ran.No
        }
    }

    private suspend fun navigate(ctx: Context, query: String): Ran = if (query.isBlank()) Ran.No else onScreen(ctx) { directions(ctx, query) }

    private fun directions(ctx: Context, query: String): Boolean {
        val q = Uri.encode(query.take(200))
        // Turn-by-turn when a nav app claims google.navigation; geo: covers the rest
        // (Organic Maps, OsmAnd). The query is only ever a place string, never a URI.
        for (uri in listOf("google.navigation:q=$q", "geo:0,0?q=$q")) {
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                return true
            } catch (_: ActivityNotFoundException) {
                // no handler for this scheme — try the next
            }
        }
        return false
    }

    private fun media(ctx: Context, control: String): Boolean {
        val key = when (control) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return false
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return true
    }

    /** The brain's whole list of alarms. The phone keeps it and rings by itself. */
    private suspend fun alarms(ctx: Context, list: String): Boolean = withContext(Dispatchers.IO) {
        val merge = AlarmStore.replace(ctx, list)
        merge.unheard.forEach { Net.alarm(it.key, on = false) }
        merge.fresh.filter { it.tell }.forEach { AlarmNotes.heSet(ctx, it) }
        true
    }

    /** "Stop the alarm": the one ringing, and any that was snoozed. False if there was neither. */
    private suspend fun stopAlarm(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val snoozed = AlarmStore.forgetSnoozed(ctx)
        val ringing = AlarmStore.ringing(ctx) != null
        if (ringing) ctx.startService(Intent(ctx, RingService::class.java).setAction(RingService.STOP))
        ringing || snoozed
    }

    private fun onOff(control: String?): Boolean? = when (control) { "on" -> true; "off" -> false; else -> null }

    private fun volume(ctx: Context, which: String, percent: Int?): Boolean {
        val stream = when (which) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            else -> return false
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        val level = (am.getStreamMaxVolume(stream) * (percent ?: return false).coerceIn(0, 100) / 100f).roundToInt()
        am.setStreamVolume(stream, level, 0)  // refused during Do Not Disturb: that's a "couldn't", from the caller
        return true
    }

    private fun torch(ctx: Context, on: Boolean): Boolean {
        val cameras = ctx.getSystemService(CameraManager::class.java)
        val light = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return false
        cameras.setTorchMode(light, on)
        return true
    }

    /** Do Not Disturb, by the user's own exceptions. Alarms get through it. */
    private fun quiet(ctx: Context, on: Boolean): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return false
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return true
    }

    /** An app by the name under its icon: just opened, with nothing passed to it. */
    private suspend fun openApp(ctx: Context, name: String): Ran {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .associate { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val launch = closest(name, apps.keys)?.let { pm.getLaunchIntentForPackage(apps.getValue(it)) } ?: return Ran.No
        return onScreen(ctx) { ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
    }

    // Android silently DROPS background activity starts (API 29+): don't ack "ran"
    // for an intent the OS binned. Visible (incl. the face in PiP) is good enough.
    private fun appVisible(ctx: Context): Boolean {
        if (CrumpetSession.showing) return true  // the assistant overlay counts, over any app
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses?.any {
            it.pid == Process.myPid() &&
                it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        } == true
    }
}

/** The app they mean: its name as said, or the shortest that starts with it, or has it as a word. */
internal fun closest(said: String, names: Collection<String>): String? {
    fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()
    val want = plain(said).removePrefix("the ").removeSuffix(" app").trim()
    if (want.isEmpty()) return null
    val joined = want.replace(" ", "")
    return names.sortedBy { it.length }.let { all ->
        all.firstOrNull { plain(it).replace(" ", "") == joined }
            ?: all.firstOrNull { plain(it).replace(" ", "").startsWith(joined) }
            ?: all.firstOrNull { " $want " in " ${plain(it)} " }
    }
}
