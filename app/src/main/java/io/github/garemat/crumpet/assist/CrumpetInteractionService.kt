package io.github.garemat.crumpet.assist

import android.Manifest
import android.app.KeyguardManager
import android.app.assist.AssistStructure
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.PowerManager
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.car.Car
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.push.PresenceService
import io.github.garemat.crumpet.ui.LiveChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Crumpet as the phone's assistant app. While it's the chosen one, Android keeps this service
 *  running (from boot), opens [CrumpetSession] on the assistant gesture, and lets the wake word
 *  open it over any app. That's what makes 24/7 listening and seeing the screen possible. */
class CrumpetInteractionService : VoiceInteractionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Called while locked, he's over the lock screen or only heard. Unlocked before that's over, they should see that he's still listening. */
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Ear.conversing.value && !CrumpetSession.showing) onWakeWord(context)
        }
    }

    override fun onReady() {
        super.onReady()
        instance = this
        runCatching { unregisterReceiver(unlocked) }
        // Exported, or it never comes: the unlock is sent by the lock screen, not by the system itself. Only Android can send either.
        ContextCompat.registerReceiver(this, unlocked, IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)  // no lock, or not locked again yet
        }, ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            val prefs = Prefs(applicationContext)
            if (prefs.alwaysListen.first() && hasMic(this@CrumpetInteractionService)) {
                ListenService.start(applicationContext)
            }
            val (base, token, _) = prefs.config()
            if (base.isNotBlank() && token.isNotBlank()) PresenceService.start(applicationContext)
        }
    }

    override fun onShutdown() {
        instance = null
        ListenService.stop(applicationContext)  // no longer the chosen assistant
        super.onShutdown()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlocked) }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_WAKE = "crumpet.wake"
        @Volatile private var instance: CrumpetInteractionService? = null

        fun isAssistant(context: Context): Boolean = isActiveService(
            context, ComponentName(context, CrumpetInteractionService::class.java),
        )

        fun hasMic(context: Context) = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        /** Open the overlay for a wake word already being answered by the [Ear]. Locked or
         *  screen-off: his face, over the lock screen ([LockFace]). The full-screen face is its own overlay. */
        fun onWakeWord(context: Context) {
            if (Ear.isHeldBy(Ear.Holder.Face)) return
            if (isLocked(context)) return LockFace.show(context)
            instance?.showSession(
                Bundle().apply { putBoolean(EXTRA_WAKE, true) },
                VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
            )
        }

        /** Would someone picking it up have to unlock it? Screen off counts: it's about to be. Not while it runs a car's screen ([Car]). */
        fun needsUnlocking(context: Context): Boolean {
            if (Car.trusted) return false
            val guard = context.getSystemService(KeyguardManager::class.java)
            return guard.isDeviceSecure &&
                (guard.isDeviceLocked || !context.getSystemService(PowerManager::class.java).isInteractive)
        }

        fun isLocked(context: Context): Boolean =
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                !context.getSystemService(PowerManager::class.java).isInteractive
    }
}

class CrumpetSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = CrumpetSession(this)
}

/** The overlay: a pill at the bottom of whatever app is open. The app stays usable around it. */
class CrumpetSession(context: Context) : VoiceInteractionSession(context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var pill: View? = null
    private var label: TextView? = null

    override fun onCreateContentView(): View {
        val dp = context.resources.displayMetrics.density
        val text = TextView(context).apply {
            setTextColor(Color.parseColor("#EAF2EC"))
            textSize = 17f
            maxWidth = (context.resources.displayMetrics.widthPixels - 120 * dp).toInt()
            // While he's talking: be quiet and listen to me instead.
            setOnClickListener { if (VoiceSession.state.value == VoiceState.Speaking) VoiceSession.interrupt() }
        }
        val close = TextView(context).apply {
            this.text = "✕"
            contentDescription = "Close"
            setTextColor(Color.parseColor("#9DB0A5"))
            textSize = 18f
            setPadding((20 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { hide() }
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((24 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F217221D"))
                cornerRadius = 32 * dp
                setStroke((1.5f * dp).toInt(), Color.parseColor("#5FBF8F"))
            }
            addView(text)
            addView(close)
        }
        label = text
        pill = row
        return FrameLayout(context).apply {
            addView(row, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                v.setPadding(0, 0, 0, bottom + (20 * dp).toInt())
                insets
            }
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        // Touches outside the pill belong to the app underneath.
        pill?.let { p ->
            val at = IntArray(2).also(p::getLocationInWindow)
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(Rect(at[0], at[1], at[0] + p.width, at[1] + p.height))
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // A fresh place check, so he knows about the gym by the next question, not up to 15 minutes later.
        io.github.garemat.crumpet.geo.PresenceWorker.kick(context)
        showing = true
        val locked = CrumpetInteractionService.isLocked(context)
        ScreenShare.begin(locked)
        val screen = SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT
        val again = args?.getBoolean(EXTRA_AGAIN) == true
        if (userDisabledShowContext and screen != 0) ScreenShare.onSwitchedOff()
        else if (showFlags and screen != screen) {
            // Android 17 QPR2+ withholds the screen from an assistant that opened itself (our wake
            // word), unless its app is already visible. The pill makes us visible, so ask once more.
            if (again || locked) ScreenShare.onNeedsButton() else askAgainOnceVisible()
        }
        if (again) return  // the conversation is already under way
        if (!CrumpetInteractionService.hasMic(context)) {
            say("Give me microphone access in the Crumpet app first.")
            closeAfter(4_000)
            return
        }
        if (args?.getBoolean(CrumpetInteractionService.EXTRA_WAKE) != true) {
            // The gesture: start listening straight away, cutting off anything being said.
            VoiceSession.interrupt()
            Ear.hold(context, Ear.Holder.Assistant)
            Ear.summon()
        }
        watching?.cancel()
        watching = scope.launch {
            launch { Ear.problem.collect { if (it != null) { say("I can't use the microphone right now."); closeAfter(3_000) } } }
            launch {
                combine(Ear.listening, VoiceSession.state, VoiceSession.hearing) { hearing, state, said ->
                    val words = LiveChat.tail(said)
                    when {
                        hearing -> words.ifBlank { "Listening…" }  // first: he may be listening while paused mid-answer
                        state == VoiceState.Thinking -> VoiceSession.note.value ?: if (words.isBlank()) "Thinking…" else "$words\nThinking…"
                        state == VoiceState.Speaking -> "Tap to interrupt"
                        else -> null
                    }
                }.collect { if (it != null) say(it) }
            }
            Ear.conversing.first { it }
            Ear.conversing.first { !it }
            val note = VoiceSession.note.value
            if (note != null) { say(note); delay(3_000) }
            hide()
        }
    }

    private fun askAgainOnceVisible() {
        scope.launch {
            repeat(20) {
                delay(50)
                if (pill?.isShown == true) {
                    delay(150)  // drawn, and known to the window manager
                    if (showing) show(
                        Bundle().apply {
                            putBoolean(CrumpetInteractionService.EXTRA_WAKE, true)
                            putBoolean(EXTRA_AGAIN, true)
                        },
                        SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT,
                    )
                    return@launch
                }
            }
        }
    }

    override fun onHandleAssist(state: AssistState) {
        val sources = buildList {
            state.assistData?.getString(Intent.EXTRA_ASSIST_PACKAGE)?.let(::add)
            state.assistStructure?.let { s ->
                s.activityComponent?.packageName?.let(::add)
                for (i in 0 until s.windowNodeCount) webDomains(s.getWindowNodeAt(i).rootViewNode, this)
            }
        }
        ScreenShare.onApp(state.index, state.count, sources)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) = ScreenShare.onScreenshot(screenshot)

    override fun onHide() {
        showing = false
        watching?.cancel()
        ScreenShare.clear()
        // Closed by the user mid-answer: stop talking. (Finished normally: nothing to stop.)
        Ear.dismiss()
        VoiceSession.interrupt()
        Ear.release(Ear.Holder.Assistant)
        super.onHide()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun say(text: String) { label?.text = text }

    private fun closeAfter(ms: Long) { scope.launch { delay(ms); hide() } }

    private fun webDomains(node: AssistStructure.ViewNode, into: MutableList<String>, depth: Int = 0) {
        node.webDomain?.let(into::add)
        if (depth < 60) for (i in 0 until node.childCount) webDomains(node.getChildAt(i), into, depth + 1)
    }

    companion object {
        private const val EXTRA_AGAIN = "crumpet.again"

        @Volatile var showing = false
            private set
    }
}

/** Android won't accept an assistant without one of these. Crumpet does his own speech
 *  recognition on the brain, so other apps asking for it are told it's unavailable. */
class NoRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent?, listener: Callback?) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }
    override fun onCancel(listener: Callback?) = Unit
    override fun onStopListening(listener: Callback?) = Unit
}
