package io.github.garemat.crumpet.ui.components

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.garemat.crumpet.audio.PcmStreamPlayer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// The app icon, come to life. His outline is from crumpet/character/ in the brain's repo, which says what he looks like;
// if he changes there, change him here and in res/drawable/ic_*.xml. Drawn on a 72 box, him at (36, 13.5) and .315 the size.
private fun path(d: String) = PathParser().parsePathString(d).toPath()
private val BODY = path("M116.1 177.8L115.5 148.1L113.7 128.9L110.6 112.4L106.4 97.5L101.2 83.6L95.1 70.4L88 58.1L80.2 46.9L71.5 37.5L62 30.4L51.8 25.8L41 " +
    "23.7L29.5 23.5L16.8 24.8L0 26.9L-16.6 29.4L-28.9 32.2L-39.9 35.7L-50.1 40L-59.7 45.5L-68.8 52.4L-77.4 60.6L-85.4 70L-92.8 80.2L-99" +
    ".4 91.2L-105 103.1L-109.6 116.4L-113 131.5L-115.1 149.7L-115.9 178.7L-118 270L118 270Z")
private val MASK = path("M-92 42Q-40 46 3 62Q46 46 98 42Q102 118 62 144Q26 152 3 118Q-20 152 -56 144Q-96 118 -92 42ZM-60 94a23 38 0 1 0 46 0a23 38 0 1 0 -4" +
    "6 0ZM20 94a23 38 0 1 0 46 0a23 38 0 1 0 -46 0Z").apply { fillType = PathFillType.EvenOdd }
private val SHINE = path("M-82 96C-76 74 -64 58 -46 48")
private val LIGHT = Color(0xFFA5E8C4)
private val MAIN = Color(0xFF5FBF8F)
private val DARK = Color(0xFF247350)
private val GREY = Color(0xFF6F7F77)
private val EYE = Color(0xFF04100A)
private val GLINT = Color(0xFFEAF2EC)
private val GROUND = listOf(Color(0xFF24503C), Color(0xFF12291F))
private val GROUND_OFF = listOf(Color(0xFF232A27), Color(0xFF191E1C))
private val VOICE = Color(0xFFD8FFE9)
private val MASK_BRUSH = Brush.verticalGradient(listOf(Color(0xFF8F6FD0), Color(0xFF553796)), 42f, 148f)
private const val S = .315f

// At rest he's droplets: where each drifts, how big, and where in him it goes.
private val DROPS = arrayOf(
    floatArrayOf(22f, 26f, 8f, 24f, 44f), floatArrayOf(48f, 22f, 6.5f, 45f, 42f), floatArrayOf(38f, 43f, 9f, 36f, 52f),
    floatArrayOf(58f, 43f, 5f, 54f, 54f), floatArrayOf(17f, 49f, 5f, 16f, 56f), floatArrayOf(47f, 62f, 5.5f, 48f, 62f),
)
private const val TOGETHER_S = .55f
private const val APART_S = 1.1f

enum class Mood { Offline, Resting, Listening, Thinking, Speaking }

/** Him, small, in a circle, showing what he's doing. [private]: the mask, only when the brain says so; he stays whole to wear it. */
@Composable
fun CrumpetAvatar(mood: Mood, modifier: Modifier = Modifier, private: Boolean = false) {
    val him = remember { SmallSlime() }
    var drawn by remember { mutableLongStateOf(0L) }
    LaunchedEffect(mood, private) {
        if (!ValueAnimator.areAnimatorsEnabled()) {  // no animations, please: straight to how it ends
            him.jumpTo(mood, private); drawn++
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                him.step(if (last == 0L) .016f else min(.1f, (now - last) / 1e9f), mood, private)
                last = now
                drawn++
            }
            if (him.settled) {
                if (mood == Mood.Offline) break        // nothing moves until something changes
                if (mood == Mood.Resting) delay(50)    // a slow drift doesn't need every frame
            }
        }
    }
    Canvas(modifier.clip(CircleShape)) {
        if (drawn >= 0) him.draw(this)
    }
}

private class SmallSlime {
    private var t = 0f
    private var whole = 0f    // 0 droplets, 1 him
    private var off = 0f
    private var up = 0f
    private var big = 1f
    private var glow = 0f
    private var lean = 0f
    private var bubbles = 0f
    private var masked = 0f
    var settled = false
        private set

    private val dots = IntArray(N * N)
    private val bitmap = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
    private val image = bitmap.asImageBitmap()
    private val at = Array(DROPS.size) { FloatArray(3) }

    fun jumpTo(mood: Mood, private: Boolean) {
        repeat(90) { step(.05f, mood, private) }
        t = 1f
    }

    fun step(dt: Float, mood: Mood, private: Boolean) {
        t += dt
        val awake = mood > Mood.Resting || (private && mood != Mood.Offline)  // droplets can't wear a mask, and it has to be seen
        whole = if (awake) min(1f, whole + dt / TOGETHER_S) else max(0f, whole - dt / APART_S)
        fun toward(v: Float, to: Float, rate: Float) = v + (to - v) * min(1f, dt * rate)
        val loud = if (mood == Mood.Speaking) PcmStreamPlayer.loudness() ?: .35f else 0f
        off = toward(off, if (mood == Mood.Offline) 1f else 0f, 4f)
        up = toward(up, if (mood == Mood.Thinking) -9f else 0f, 7f)
        big = toward(big, if (mood == Mood.Listening) 1.06f else 1f, 7f)
        glow = toward(glow, if (mood == Mood.Speaking) .15f + .75f * loud else 0f, if (.15f + .75f * loud > glow) 24f else 12f)
        bubbles = toward(bubbles, if (mood == Mood.Thinking) 1f else 0f, 7f)
        masked = toward(masked, if (private) 1f else 0f, 9f)
        lean = toward(lean, when (mood) { Mood.Listening -> -3f; Mood.Speaking -> sin(t * 2.2f) * 1.6f; else -> 0f }, 6f)
        settled = whole == (if (awake) 1f else 0f) && abs(off - (if (mood == Mood.Offline) 1f else 0f)) < .01f
    }

    fun draw(scope: DrawScope) = with(scope) {
        val u = size.minDimension / 72f
        val gather = ease(whole / .7f)
        val rise = ease((whole - .2f) / .6f)
        val open = ease((whole - .72f) / .28f)
        withTransform({ scale(u, u, Offset.Zero) }) {
            val box = Size(72f, 72f)
            drawRect(Brush.verticalGradient(GROUND.zip(GROUND_OFF) { a, b -> lerp(a, b, off) }, 0f, 72f), size = box)
            drawCircle(Brush.radialGradient(listOf(MAIN.copy(alpha = .45f * (1 - off)), MAIN.copy(alpha = 0f)), Offset(36f, 46f), 38f), 38f, Offset(36f, 46f))
            val breath = 1 + .012f * sin(t * 2.4f)
            withTransform({
                rotate(lean * rise, Offset(36f, 72f))
                scale(big / breath, big * breath, Offset(36f, 72f))
            }) {
                if (rise < 1f) drops(gather)
                if (rise > 0f) withTransform({ translate(36f, 13.5f + (1 - rise) * 56f); scale(S, S, Offset.Zero) }) { him(rise, open) }
            }
            if (bubbles > .02f) for (i in 0..2) {
                val p = (t * .5f + i / 3f) % 1f
                drawCircle(Color(0xFF7FD9AB), 2f + .3f * i, Offset(floatArrayOf(44f, 33f, 50f)[i] + 2 * sin(p * 6 + i), 22 - p * 22),
                    alpha = (sin(p * PI.toFloat()) * open * bubbles).coerceIn(0f, 1f))
            }
        }
    }

    private fun DrawScope.him(rise: Float, open: Float) {
        // The same light as the droplets have, wherever he is on his way up.
        val shift = (1 - rise) * 56f / S
        drawPath(BODY, Brush.verticalGradient(0f to faded(LIGHT), .45f to faded(MAIN), 1f to faded(DARK), startY = 21f - shift, endY = 186f - shift))
        if (glow > .01f) drawPath(BODY, Brush.radialGradient(listOf(VOICE.copy(alpha = glow.coerceIn(0f, 1f)), VOICE.copy(alpha = 0f)), Offset(4f, 165f), 105f))
        if (open <= 0f) return
        drawPath(SHINE, Color.White.copy(alpha = .6f * open), style = Stroke(9f, cap = StrokeCap.Round))
        if (masked > .01f) withTransform({ translate(0f, -(1 - masked) * 90f) }) { drawPath(MASK, MASK_BRUSH, alpha = masked * open) }
        val lid = open * if (t % 4.6f > 4.45f) .1f else 1f
        for (x in EYES) {
            val y = 94f + up
            drawOval(EYE, Offset(x - 16f, y - 32f * lid), Size(32f, 64f * lid))
            if (lid > .5f) drawCircle(GLINT, 5.5f, Offset(x - 5f, y - 13f * lid))
        }
    }

    /** Droplets that run together where they touch, worked out a dot at a time. */
    private fun DrawScope.drops(gather: Float) {
        val drift = 1 - off
        DROPS.forEachIndexed { i, d ->
            val x = d[0] + drift * 1.7f * sin(t * .55f + i * 2.1f)
            val y = d[1] + drift * 1.9f * cos(t * .47f + i * 1.7f) + off * (65 - d[1]) * .95f
            at[i][0] = x + (d[3] - x) * gather
            at[i][1] = y + (d[4] - y) * gather
            at[i][2] = d[2] + 4f * gather
        }
        val k = 72f / N
        for (j in 0 until N) {
            val y = (j + .5f) * k
            val f = (y - 20f) / 52f
            val rgb = lerp(if (f < .45f) lerp(LIGHT, MAIN, (f / .45f).coerceIn(0f, 1f)) else lerp(MAIN, DARK, ((f - .45f) / .55f).coerceIn(0f, 1f)), GREY, off * .85f)
                .toArgb() and 0xFFFFFF
            for (i in 0 until N) {
                val x = (i + .5f) * k
                var sum = 0f
                for (b in at) {
                    val q = b[2] * b[2] / ((x - b[0]) * (x - b[0]) + (y - b[1]) * (y - b[1]) + .01f)
                    sum += q * q
                }
                dots[j * N + i] = ((((sum - .8f) / .4f).coerceIn(0f, 1f) * (1 - .35f * off) * 255).toInt() shl 24) or rgb
            }
        }
        bitmap.setPixels(dots, 0, N, 0, 0, N, N)
        drawImage(image, IntOffset.Zero, IntSize(N, N), IntOffset.Zero, IntSize(72, 72), filterQuality = FilterQuality.Medium)
    }

    private fun faded(c: Color) = lerp(c, GREY, off * .85f).copy(alpha = 1 - .35f * off)

    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private companion object {
        const val N = 108
        val EYES = floatArrayOf(-37f, 43f)
    }
}
