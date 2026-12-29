package io.github.garemat.crumpet.alarm

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import io.github.garemat.crumpet.R

/** Over the lock screen while it rings. Plain views and nothing from the rest of the app, so there's little that can go wrong. */
class RingActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
    }

    override fun onStart() {
        super.onStart()
        RingService.onQuiet = { finish() }
        if (RingService.current == null) finish()  // stopped from the notification meanwhile
    }

    override fun onDestroy() {
        if (isFinishing) RingService.onQuiet = null
        super.onDestroy()
    }

    private fun show(intent: Intent) {
        val alarm = RingService.read(intent) ?: return finish()
        val dp = resources.displayMetrics.density
        fun px(n: Int) = (n * dp).toInt()
        val ink = getColor(R.color.alarm_ink)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(28), px(48), px(28), px(48))
        }
        fun text(words: String, size: Float, colour: Int) = column.addView(TextView(this).apply {
            text = words; textSize = size; setTextColor(colour); gravity = Gravity.CENTER; setPadding(0, px(8), 0, 0)
        })
        fun gap(weight: Float) = column.addView(View(this), LinearLayout.LayoutParams(0, 0, weight))
        fun button(words: String, fill: Int, colour: Int, action: String) = column.addView(Button(this).apply {
            text = words; textSize = 22f; isAllCaps = false; setTextColor(colour); stateListAnimator = null
            background = GradientDrawable().apply { cornerRadius = 24 * dp; color = ColorStateList.valueOf(fill) }
            setOnClickListener { tell(action) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(84)).apply { topMargin = px(16) })

        // He gets what room is left, so on a small screen it's him that shrinks and never the buttons.
        runCatching { column.addView(Hopper(this), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2.2f)) }.onFailure { gap(1f) }
        column.addView(TextClock(this).apply { textSize = 84f; setTextColor(ink); gravity = Gravity.CENTER })
        text(alarm.label.ifBlank { "Alarm" }, 26f, ink)
        if (alarm.why.isNotBlank()) text(alarm.why.replaceFirstChar { it.uppercase() }, 16f, getColor(R.color.alarm_muted))
        gap(1f)
        if (!alarm.timer) button("Snooze ${RingService.SNOOZE_MINUTES} minutes", getColor(R.color.alarm_button), ink, RingService.SNOOZE)
        button("Stop", getColor(R.color.alarm_stop), getColor(R.color.ground), RingService.STOP)
        setContentView(column)
    }

    private fun tell(action: String) {
        startService(Intent(this, RingService::class.java).setAction(action))
        finish()
    }

    /** The volume buttons snooze: findable with your eyes shut. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) tell(if (RingService.current?.timer == true) RingService.STOP else RingService.SNOOZE)
        return true
    }

    companion object {
        fun intent(context: Context, alarm: Alarm): Intent =
            RingService.write(Intent(context, RingActivity::class.java), alarm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
