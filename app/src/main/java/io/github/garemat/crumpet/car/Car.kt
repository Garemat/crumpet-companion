package io.github.garemat.crumpet.car

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Whether the phone is running Android Auto in a car, asked the way androidx.car.app's CarConnection does.
 *
 *  There he answers as on an unlocked phone, whoever is speaking: the user's decision. It takes an unlock while the car is connected, or the phone being
 *  open when it connects, and it ends when the car does. */
object Car {
    private const val CHANGED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    private const val AUTHORITY = "androidx.car.app.connection"
    private const val PROJECTING = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile var connected = false
        private set

    /** Connected, and unlocked at some point since. */
    @Volatile var trusted = false
        private set

    fun watch(context: Context) {
        val app = context.applicationContext
        // Exported, as Android Auto and the lock screen are other apps. A made-up one only makes him ask again.
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == CHANGED) look(app) else now(connected, locked(app))
            }
        }, IntentFilter(CHANGED).apply { addAction(Intent.ACTION_USER_PRESENT) }, ContextCompat.RECEIVER_EXPORTED)
        look(app)
    }

    private fun look(app: Context) = scope.launch(Dispatchers.IO) {
        val state = runCatching {
            app.contentResolver.query(Uri.Builder().scheme("content").authority(AUTHORITY).build(), arrayOf("CarConnectionState"), null, null, null)
                ?.use { if (it.moveToNext()) it.getInt(0) else 0 }
        }.getOrNull() ?: 0
        launch(Dispatchers.Main.immediate) {
            now(state == PROJECTING, locked(app))
            Log.i("Car", "connected=$connected trusted=$trusted")
        }
    }

    private fun locked(app: Context) = app.getSystemService(KeyguardManager::class.java).isDeviceLocked

    internal fun now(connected: Boolean, locked: Boolean) {
        this.connected = connected
        trusted = connected && (trusted || !locked)
    }
}
