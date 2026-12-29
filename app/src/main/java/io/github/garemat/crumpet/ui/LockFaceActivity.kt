package io.github.garemat.crumpet.ui

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.assist.LockFace
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.data.Prefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Him over the lock screen, when he's called while the phone is locked ([LockFace]). Anyone can see it, so all it
 *  shows is what he hears them say, to check he got it right, and only until he's answering: not what he says, nor what an alarm is called. It opens nothing by itself: Android asks for the unlock. */
@RequiresApi(27)
class LockFaceActivity : ComponentActivity() {
    private lateinit var him: SlimeView
    private lateinit var words: TextView
    private lateinit var said: TextView
    private var then: (() -> Unit)? = null   // to do once it's unlocked
    private var asking: Job? = null
    private var seen = false                 // on a phone that was asleep, it's stopped and started again on its way up

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = opened()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (intent.getBooleanExtra(DIM, false)) window.attributes = window.attributes.apply { screenBrightness = .03f }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val dp = resources.displayMetrics.density
        him = SlimeView(this) { finish() }  // no brain to draw him, or to answer
        words = TextView(this).apply {
            setTextColor(Color.parseColor("#EAF2EC"))
            textSize = 20f
            gravity = Gravity.CENTER
        }
        said = TextView(this).apply {
            setTextColor(Color.parseColor("#B9C7BE"))
            textSize = 17f
            alpha = 0f
            gravity = Gravity.CENTER
            setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), (16 * dp).toInt())
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(him)
            addView(touchLayer(context) { tapped() })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, (64 * dp).toInt())
                addView(said, LinearLayout.LayoutParams(-1, -2))
                addView(words, LinearLayout.LayoutParams(-1, -2))
            }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        })
        // Exported, or it never comes: the unlock is sent by the lock screen, not by the system itself. Only Android can send it.
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        LockFace.current = this
        Ear.hold(applicationContext, Ear.Holder.Locked)
        lifecycleScope.launch {
            val (base, token, _) = Prefs(this@LockFaceActivity).config()
            if (!him.open(base, token, quiet = true)) return@launch finish()
            him.follow()
        }
        stayWhileBusy()
        showWhatHeHears()
    }

    private fun stayWhileBusy() = lifecycleScope.launch {
        combine(Ear.conversing, VoiceSession.state) { talking, state -> talking || state != VoiceState.Idle }.distinctUntilChanged()
            .collectLatest { busy ->
                if (busy) return@collectLatest
                asking?.join()
                delay(LINGER_MS)
                finish()
            }
    }

    private fun showWhatHeHears() = lifecycleScope.launch {
        combine(VoiceSession.hearing, VoiceSession.heard, VoiceSession.state) { hearing, heard, state ->
            hearing.ifEmpty { heard } to (hearing.isEmpty() && state != VoiceState.Thinking)
        }.distinctUntilChanged().collectLatest { (heard, answering) ->
            if (heard.isNotEmpty() && !answering) {
                said.animate().cancel()
                said.text = LiveChat.tail(heard)
                said.alpha = 1f
                return@collectLatest
            }
            if (said.alpha == 0f) return@collectLatest  // from before he was called: not for this screen
            if (heard.isNotEmpty()) {
                said.text = LiveChat.tail(heard)
                delay(READ_MS)  // a quick answer still leaves time to read it
            }
            said.animate().alpha(0f).setDuration(FADE_MS).withEndAction { said.text = "" }
        }
    }

    private fun tapped() {
        if (onTap(Ear.conversing.value, VoiceSession.state.value) == Tap.Stop) hush() else Ear.summon()
    }

    private fun hush() {
        Ear.dismiss()
        VoiceSession.interrupt()
    }

    /** Bring up Android's own unlocking. [andThen] is done as soon as it is, and forgotten if it's called off. */
    fun unlock(andThen: (() -> Unit)? = null) {
        if (andThen != null) then = andThen
        words.text = "Unlock to carry on"
        asking?.cancel()
        asking = lifecycleScope.launch { delay(LockFace.WAIT_MS); calledOff() }
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = opened()
            override fun onDismissCancelled() = calledOff()
            override fun onDismissError() = calledOff()
        })
    }

    private fun opened() {
        Log.d(TAG, "unlocked")
        asking?.cancel()
        then?.let { it() }
        then = null
        finish()  // the assistant's bar takes over, if he's still talking
    }

    private fun calledOff() {
        Log.d(TAG, "not unlocked")
        LockFace.refused = true
        then = null
        words.text = ""
        asking?.cancel()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) seen = true
    }

    /** Swiped away, or the power button: he's been put away, so he stops. Not while Android has its unlocking up. */
    override fun onStop() {
        super.onStop()
        if (!seen || asking?.isActive == true || isFinishing) return
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) hush()
        finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlocked) }
        if (LockFace.current === this) LockFace.current = null
        Ear.release(Ear.Holder.Locked)
        him.destroy()
        super.onDestroy()
    }

    companion object {
        const val DIM = "crumpet.dim"
        private const val LINGER_MS = 5_000L
        private const val READ_MS = 2_000L
        private const val FADE_MS = 400L
        private const val TAG = "LockFace"
    }
}
