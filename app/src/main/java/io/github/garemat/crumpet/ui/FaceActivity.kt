package io.github.garemat.crumpet.ui

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.audio.PcmStreamPlayer
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
        // The brain's state WS (GATEWAY_WS_PORT default). The face page connects itself
        // via its ?ws=…&token=… params; auth is the device's GATEWAY_WS_TOKENS entry.
        private const val STATE_WS_PORT = 8800
        private const val DOUBLE_TAP_MS = 400L
    }

    private var web: WebView? = null
    private var lastTap = 0L
    private var doing: String? = null  // what this phone's face should show
    private var handsFreeJob: kotlinx.coroutines.Job? = null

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

        val view = WebView(this).apply {
            settings.javaScriptEnabled = true   // the face IS a JS animation
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {  // keep navigation in-view
                override fun onPageFinished(view: WebView?, url: String?) = showState()
            }
            setBackgroundColor(android.graphics.Color.BLACK)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        web = view
        val dp = resources.displayMetrics.density
        val words = android.widget.TextView(this).apply {  // what they're saying, as he makes it out
            setTextColor(android.graphics.Color.parseColor("#EAF2EC"))
            textSize = 20f
            gravity = android.view.Gravity.CENTER
            setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), (48 * dp).toInt())
        }
        // Clear, and over all of him: the page has nothing to press, and would replace the description with its title.
        val touch = android.view.View(this).apply {
            contentDescription = "Crumpet. Tap to talk, or to stop him"
            setOnClickListener { tapped() }
        }
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {  // a view alone takes a swipe for a tap
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent) = touch.performClick()
        })
        @Suppress("ClickableViewAccessibility")  // it does call performClick, by way of the detector
        touch.setOnTouchListener { _, e -> taps.onTouchEvent(e); true }
        setContentView(android.widget.FrameLayout(this).apply {
            addView(view)
            addView(touch)
            addView(words, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        })
        lifecycleScope.launch {
            VoiceSession.hearing.collect { words.text = if (isInPictureInPictureMode) "" else LiveChat.tail(it) }
        }

        lifecycleScope.launch {
            val (base, token, _) = Prefs(this@FaceActivity).config()
            val host = Uri.parse(base).host
            if (base.isBlank() || host == null) {
                finish()  // not paired — nothing to show
                return@launch
            }
            view.loadUrl("$base/face?ws=$host:$STATE_WS_PORT/ws&token=$token")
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
            // Drive THIS phone's face from its own turn state — instant and accurate, so it
            // leaves "listening" the moment capture ends instead of waiting on a brain frame
            // (which lagged behind STT — the "stays listening" the field report flagged).
            launch {
                combine(Ear.listening, VoiceSession.state) { listening, st ->
                    when {
                        listening -> "listening"
                        st == VoiceState.Thinking -> "thinking"
                        st == VoiceState.Speaking -> "speaking"
                        else -> "idle"
                    }
                }.distinctUntilChanged().collect { s -> doing = s; showState() }
            }
            launch {
                // He moves with his real voice, which only this phone hears.
                VoiceSession.state.collectLatest { st ->
                    while (st == VoiceState.Speaking) {
                        PcmStreamPlayer.loudness()?.let { web?.evaluateJavascript("window.crumpetFaceLevel && window.crumpetFaceLevel($it)", null) }
                        kotlinx.coroutines.delay(33)
                    }
                }
            }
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
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastTap < DOUBLE_TAP_MS) return  // a double tap would start him and stop him again
        lastTap = now
        window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val means = onTap(Ear.conversing.value, VoiceSession.state.value)
        android.util.Log.d("VoiceTiming", "tapped: $means")
        when (means) {
            Tap.Stop -> { Ear.dismiss(); VoiceSession.interrupt() }
            Tap.Listen ->
                if (handsFreeJob != null) Ear.summon()
                else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Told again once the page has loaded: he may already be talking when the face is opened. */
    private fun showState() {
        doing?.let { web?.evaluateJavascript("window.crumpetFaceState && window.crumpetFaceState('$it')", null) }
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

    override fun onStop() {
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
