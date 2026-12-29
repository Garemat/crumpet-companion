package io.github.garemat.crumpet.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** The conversation, on his face: what he's saying above him, and below him what he hears them say. */
class FaceWords(context: Context) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val his = line("#A9E8C3", 22f)
    private val theirs = line("#EAF2EC", 18f)

    init {
        addView(his, LayoutParams(-1, -1))
        addView(theirs, LayoutParams(-1, -2, Gravity.BOTTOM))
        theirs.setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), (104 * dp).toInt())
    }

    private fun line(colour: String, size: Float) = TextView(context).apply {
        setTextColor(Color.parseColor(colour))
        textSize = size
        gravity = Gravity.CENTER
        alpha = 0f
    }

    /** Just over his head; on its side the screen only has room there under what he's working on, which the page puts at the top. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = (32 * dp).toInt()
        val wide = w > h
        his.gravity = Gravity.CENTER_HORIZONTAL or if (wide) Gravity.TOP else Gravity.BOTTOM
        his.setPadding(side, if (wide) h * 17 / 100 else (48 * dp).toInt(), side, if (wide) 0 else h * 56 / 100)
    }

    /** Until cancelled. Nothing is shown while [hidden]. */
    suspend fun follow(hidden: Flow<Boolean>) = hidden.distinctUntilChanged().collectLatest { hide ->
        for (line in listOf(his, theirs)) { line.animate().cancel(); line.alpha = 0f; line.text = "" }
        if (!hide) coroutineScope {
            launch { showTheirs() }
            launch { showHis() }
        }
    }

    private suspend fun showTheirs() {
        combine(VoiceSession.hearing, VoiceSession.heard, VoiceSession.state) { hearing, heard, state ->
            hearing.ifEmpty { heard } to (hearing.isEmpty() && state != VoiceState.Thinking)
        }.distinctUntilChanged().collectLatest { (heard, answering) ->
            if (heard.isNotEmpty() && !answering) return@collectLatest theirs.say(heard)
            if (theirs.alpha == 0f) return@collectLatest  // from before he was called: not for this screen
            if (heard.isNotEmpty()) {
                theirs.text = LiveChat.tail(heard)
                delay(READ_MS)  // a quick answer still leaves time to read it
            }
            theirs.fade()
        }
    }

    private suspend fun showHis() = VoiceSession.state.collectLatest { state ->
        while (state == VoiceState.Speaking) {
            VoiceSession.saying().let { if (it.isNotEmpty()) his.say(it) }
            delay(80)
        }
        if (his.alpha == 0f) return@collectLatest
        delay(AFTER_MS)
        his.fade()
    }

    private fun TextView.say(words: String) {
        animate().cancel()
        val shown = LiveChat.tail(words, MOST)
        if (text.toString() != shown) text = shown
        alpha = 1f
    }

    private fun TextView.fade() { animate().alpha(0f).setDuration(FADE_MS).withEndAction { text = "" } }

    private companion object {
        const val MOST = 200
        const val READ_MS = 2_000L
        const val AFTER_MS = 1_200L
        const val FADE_MS = 400L
    }
}
