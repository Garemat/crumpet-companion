package io.github.garemat.crumpet.assist

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.util.Log
import io.github.garemat.crumpet.ui.LockFaceActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/** His face on a locked phone, and asking for it to be unlocked. Main thread only. */
object LockFace {
    const val WAIT_MS = 45_000L  // the brain keeps a question for a minute
    private const val LOOK_MS = 250L
    private const val DARK_LUX = 3f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var current: LockFaceActivity? = null

    /** They called the unlocking off, or left it: whatever waits for it can stop. */
    var refused = false

    /** Called while locked: show him, unless nobody could see it. A false alarm in a pocket shouldn't light the screen. */
    fun show(context: Context) {
        if (Build.VERSION.SDK_INT < 27 || current != null) return
        scope.launch {
            val near = async { sense(context, Sensor.TYPE_PROXIMITY) }
            val light = async { sense(context, Sensor.TYPE_LIGHT) }
            val covered = near.await()?.let { (value, most) -> value < min(most, 5f) } ?: false  // face down counts
            val dark = light.await()?.let { it.first < DARK_LUX } ?: false
            Log.d("LockFace", "covered=$covered dark=$dark")
            if (covered || current != null || !Ear.conversing.value || !CrumpetInteractionService.isLocked(context)) return@launch
            // Android lets the phone's assistant do this from the background.
            runCatching {
                context.startActivity(Intent(context, LockFaceActivity::class.java).putExtra(LockFaceActivity.DIM, dark)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
            }.onFailure { Log.w("LockFace", "couldn't show him", it) }
        }
    }

    /** Ask for the unlock. False if he isn't on screen to ask. */
    fun unlock(andThen: (() -> Unit)? = null): Boolean {
        refused = false
        val face = current ?: return false
        if (Build.VERSION.SDK_INT >= 27) face.unlock(andThen)
        return true
    }

    /** What a sensor says now, and the most it can say; null if it isn't there or doesn't answer. */
    private suspend fun sense(context: Context, type: Int): Pair<Float, Float>? {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager.getDefaultSensor(type) ?: return null
        val said = Channel<Float>(Channel.CONFLATED)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { said.trySend(event.values[0]) }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST)) return null
        return try { withTimeoutOrNull(LOOK_MS) { said.receive() }?.let { it to sensor.maximumRange } } finally { manager.unregisterListener(listener) }
    }
}
