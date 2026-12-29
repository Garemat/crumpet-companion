package io.github.garemat.crumpet.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.audio.PcmStreamPlayer
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Him, filling the screen: the brain's own `GET /face`, showing what THIS phone is doing. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")  // the face IS a JS animation
class SlimeView(context: Context, private val onLost: () -> Unit = {}) : WebView(context) {
    private var doing: String? = null

    init {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webViewClient = object : WebViewClient() {  // keep navigation in-view
            override fun onPageFinished(view: WebView?, url: String?) = showState()
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) onLost()
            }
        }
        setBackgroundColor(android.graphics.Color.BLACK)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    /** [quiet]: no words on it, for a screen anyone can see. False if there's no brain set up to ask. */
    fun open(base: String, token: String, quiet: Boolean = false): Boolean {
        val host = Uri.parse(base).host
        if (base.isBlank() || host == null) return false
        loadUrl("$base/face?ws=$host:$STATE_WS_PORT/ws&token=$token" + if (quiet) "&quiet=1" else "")
        return true
    }

    /** Drive him from this phone's own turn: instant, and right, so he leaves "listening" the moment the capture ends
     *  instead of waiting on a brain frame (which lagged behind STT). Until cancelled. */
    suspend fun follow() = coroutineScope {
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
                    PcmStreamPlayer.loudness()?.let { evaluateJavascript("window.crumpetFaceLevel && window.crumpetFaceLevel($it)", null) }
                    delay(33)
                }
            }
        }
    }

    /** Told again once the page has loaded: he may already be talking when the face is opened. */
    private fun showState() {
        doing?.let { evaluateJavascript("window.crumpetFaceState && window.crumpetFaceState('$it')", null) }
    }

    private companion object {
        // The brain's state WS (GATEWAY_WS_PORT default). The face page connects itself
        // via its ?ws=…&token=… params; auth is the device's GATEWAY_WS_TOKENS entry.
        const val STATE_WS_PORT = 8800
    }
}

/** Clear, and over all of him: the page has nothing to press, and would replace the description with its title. */
fun touchLayer(context: Context, onTap: (android.view.View) -> Unit) = android.view.View(context).apply {
    contentDescription = "Crumpet. Tap to talk, or to stop him"
    var last = 0L
    setOnClickListener {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - last < DOUBLE_TAP_MS) return@setOnClickListener  // a double tap would start him and stop him again
        last = now
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        onTap(it)
    }
    val taps = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {  // a view alone takes a swipe for a tap
        override fun onDown(e: android.view.MotionEvent) = true
        override fun onSingleTapUp(e: android.view.MotionEvent) = performClick()
    })
    @Suppress("ClickableViewAccessibility")  // it does call performClick, by way of the detector
    setOnTouchListener { _, e -> taps.onTouchEvent(e); true }
}

private const val DOUBLE_TAP_MS = 400L
