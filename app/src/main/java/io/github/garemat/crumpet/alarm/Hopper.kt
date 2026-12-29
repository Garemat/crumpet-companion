package io.github.garemat.crumpet.alarm

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import io.github.garemat.crumpet.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Him, hopping, on the screen of an alarm. One picture moved about, so nothing here can stop the alarm; with animations off he just sits there. */
class Hopper(context: Context) : ImageView(context) {
    private var at = 0f
    private val hops = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = HOP_MS
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { at = it.animatedValue as Float; invalidate() }
    }

    init {
        scaleType = ScaleType.FIT_CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setImageResource(R.drawable.alarm_slime)
    }

    // Moves the drawing, not the view: a view that never keeps still has screen readers told of a change at every frame.
    override fun onDraw(canvas: Canvas) {
        val (up, tall) = hop(at)
        canvas.save()
        canvas.translate(0f, -up * min(width / BOX_W, height / BOX_H))
        canvas.scale(2 - tall, tall, width / 2f, height.toFloat())
        super.onDraw(canvas)
        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ValueAnimator.areAnimatorsEnabled()) hops.start()
    }

    override fun onDetachedFromWindow() {
        hops.cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val HOP_MS = 870L      // 1.15 a second
        const val BOX_W = 300f
        const val BOX_H = 260f
    }
}

/** [at]: how far through one hop, 0 to 1. How high he is, in his own units, and how tall: crumpet/character's slime.js, _hop. */
fun hop(at: Float): Pair<Float, Float> {
    fun arc(x: Float) = sin(PI.toFloat() * x.coerceIn(0f, 1f))
    val air = (at - .22f) / .56f
    return if (air > 0 && air < 1) arc(air) * 56f to 1 + .1f * arc(air)
    else 0f to 1 - .2f * arc((if (at < .22f) at else 1 - at) / .22f)
}
