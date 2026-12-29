package io.github.garemat.crumpet.push

import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.net.Net

/** Tells the brain when the phone is picked up and put down, and what alarm is next on it from any app: how he knows they've gone to
 *  bed late, and that a morning is already covered (brain: core/alarms.py). Times only, never what was on the screen. Being unlocked is what
 *  counts, so a look at the clock on the lock screen doesn't. */
class ScreenWatch(private val context: Context) : BroadcastReceiver() {
    private val saved = context.getSharedPreferences("screen_watch", Context.MODE_PRIVATE)
    private var upSince: Long? = null

    fun start() {
        if (inUse()) upSince = System.currentTimeMillis()
        // Exported, or the unlock never comes: the lock screen sends it, not the system itself. Only Android can send any of these.
        ContextCompat.registerReceiver(context, this, IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
        }, ContextCompat.RECEIVER_EXPORTED)
    }

    fun stop() {
        runCatching { context.unregisterReceiver(this) }
    }

    override fun onReceive(c: Context, intent: Intent) {
        val now = System.currentTimeMillis()
        when (intent.action) {
            Intent.ACTION_USER_PRESENT -> upSince = now
            Intent.ACTION_SCREEN_OFF -> {
                val up = upSince ?: return  // never unlocked: only a glance
                saved.edit().putLong(DOWN, now).putLong(UP, now - up).apply()
                upSince = null
            }
        }
        tell()
    }

    fun tell() {
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock
        val up = upSince
        Net.phone(
            on = up != null,
            at = up ?: saved.getLong(DOWN, 0),  // 0: not known
            up = if (up == null) saved.getLong(UP, 0) else 0,
            next = next?.triggerTime ?: 0,
            mine = next?.showIntent?.creatorPackage == context.packageName,
        )
    }

    private fun inUse() = context.getSystemService(PowerManager::class.java).isInteractive &&
        !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private companion object {
        const val DOWN = "down"
        const val UP = "up"
    }
}
