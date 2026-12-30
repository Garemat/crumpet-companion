package io.github.garemat.crumpet.ui

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.launch

enum class Tap { Listen, Stop }

/** What a tap on him means: anything under way stops, otherwise he listens. */
fun onTap(conversing: Boolean, voice: VoiceState) = if (conversing || voice != VoiceState.Idle) Tap.Stop else Tap.Listen

/** Full-screen Crumpet: a WebView on the brain's own `GET /face` (the SAME animated face
 *  the desk shells use), fed live by the state WS. Leaving the app drops it into native
 *  picture-in-picture — Crumpet floats over Maps/whatever, with a PiP mic action driving
 *  the shared [VoiceSession] — and a tap expands him back. While the face is on screen it
 *  also holds the on-device "hey crumpet" wake word open ([Ear]) so you can talk to it
 *  hands-free, whether or not always-listening is on. Design: car-mode.md. */
class FaceActivity : ComponentActivity() {

    companion object {
        private const val ACTION_PTT = "io.github.garemat.crumpet.PTT"
    }

    private var web: SlimeView? = null
    private var handsFreeJob: kotlinx.coroutines.Job? = null
    private val small = kotlinx.coroutines.flow.MutableStateFlow(false)  // the little floating window: no room for words

    private val ptt = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Mic permission is granted from the chat screen's mic button; without it the
            // session surfaces its note there. PiP can't walk a permission dialog.
            VoiceSession.toggle(context)
        }
    }

    private val micPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) startHandsFree() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(this, ptt, IntentFilter(ACTION_PTT),
            ContextCompat.RECEIVER_NOT_EXPORTED)

        // Edge-to-edge, no bars, screen held awake — it's a face on a dash/desk mount.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val view = SlimeView(this)
        web = view
        val words = FaceWords(this)
        setContentView(android.widget.FrameLayout(this).apply {
            addView(view)
            addView(touchLayer(context) { tapped() })
            addView(words)
        })
        lifecycleScope.launch {
            words.follow(small)
        }

        lifecycleScope.launch {
            val (base, token, _) = Prefs(this@FaceActivity).config()
            if (!view.open(base, token)) finish()  // not paired — nothing to show
        }

        applyPipParams(VoiceSession.state.value)
        lifecycleScope.launch {
            // Keep the PiP action's icon honest (mic ↔ stop) as the session moves.
            VoiceSession.state.collect { applyPipParams(it) }
        }
    }

    /** Hold the ear open while the face is up. onStart calls this if the mic's granted, else
     *  asks once; onStop lets go (background listening, if on, carries on by itself). */
    private fun startHandsFree() {
        if (handsFreeJob != null) return
        Ear.hold(applicationContext, Ear.Holder.Face)
        handsFreeJob = lifecycleScope.launch {
            launch { web?.follow() }
            launch {
                Ear.problem.collect { msg ->
                    if (msg != null) android.widget.Toast.makeText(
                        this@FaceActivity, "Hands-free off: $msg", android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    /** Tap him: he listens, without the wake word. Tap while he's busy and he stops: what he was asked still gets its
     *  answer in the chat, it just isn't said. */
    private fun tapped() {
        val means = onTap(Ear.conversing.value, VoiceSession.state.value)
        android.util.Log.d("VoiceTiming", "tapped: $means")
        when (means) {
            Tap.Stop -> { Ear.dismiss(); VoiceSession.interrupt() }
            Tap.Listen ->
                if (handsFreeJob != null) Ear.summon()
                else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun stopHandsFree() {
        handsFreeJob?.cancel()
        handsFreeJob = null
        Ear.release(Ear.Holder.Face)
    }

    /** Auto-enter on API 31+; onUserLeaveHint covers older devices. */
    private fun applyPipParams(state: VoiceState) {
        val icon = if (state == VoiceState.Recording) R.drawable.ic_pip_stop else R.drawable.ic_pip_mic
        val label = if (state == VoiceState.Recording) "Stop and send" else "Talk to Crumpet"
        val action = RemoteAction(
            Icon.createWithResource(this, icon), label, label,
            PendingIntent.getBroadcast(
                this, 0,
                Intent(ACTION_PTT).setPackage(packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(1, 1))
            .setActions(listOf(action))
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(true) }
            .build()
        setPictureInPictureParams(params)
    }

    // Full-screen face = engaged: the brain parks its workshop so every turn is snappy
    // (car-mode.md — engagement, not location). onStop doesn't fire while in PiP, so a
    // face floating over Maps keeps the workshop parked — exactly the driving case.
    override fun onStart() {
        super.onStart()
        Net.engaged(true)
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) startHandsFree()
        else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    /** Left full screen, by any way out: he finishes what he's saying, but whatever's said next isn't for him. His name still
     *  wakes him, in the little window or if he listens in the background. */
    private fun left() {
        if (Ear.conversing.value) Ear.dismiss()
        if (VoiceSession.state.value == VoiceState.Recording) VoiceSession.interrupt()
    }

    /** The first sign of leaving. The little window only says so once it has finished shrinking, seconds later on a slow phone. */
    override fun onPause() {
        super.onPause()
        if (!isChangingConfigurations) left()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        small.value = isInPictureInPictureMode
    }

    override fun onStop() {
        if (!isChangingConfigurations) left()
        Net.engaged(false)
        stopHandsFree()
        super.onStop()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterPictureInPictureMode(PictureInPictureParams.Builder()
                .setAspectRatio(Rational(1, 1)).build())
        }
    }

    override fun onDestroy() {
        stopHandsFree()
        unregisterReceiver(ptt)
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
