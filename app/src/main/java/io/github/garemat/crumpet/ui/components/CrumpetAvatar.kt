package io.github.garemat.crumpet.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.SurfaceHigh

private fun path(d: String) = PathParser().parsePathString(d).toPath()
private val SHELL = path("M22 200C22 128 62 92 120 92s98 36 98 108z")
private val HEAD = path("M68 128c0-34 22-56 52-56s52 22 52 56-20 56-52 56-52-22-52-56z")
private val CHEEK = path("M120 184c32 0 52-22 52-56 0-20-8-36-20-46 4 50-12 86-54 98 7 3 14 4 22 4z")
private val HAT = path("M84 76l-4-58c24-8 56-8 80 0l-4 58z")
private val BAND = path("M83 56h74l-1.5 18h-71z")
private val BROWS = path("M86 104h26M128 102l26-4")
private val SMILE = path("M106 152c10 7 22 7 34-2")
private val DARK = Color(0xFF1C5E41)
private val HAT_BLACK = Color(0xFF050807)

/** The turtle, small, in a circle. He breathes a little; more when he's busy ([active]). */
@Composable
fun CrumpetAvatar(modifier: Modifier = Modifier, active: Boolean = false) {
    val t = rememberInfiniteTransition(label = "breathe")
    val breath by t.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.06f else 1.02f,
        animationSpec = infiniteRepeatable(tween(if (active) 1600 else 4200), RepeatMode.Reverse),
        label = "scale",
    )
    Canvas(modifier.clip(CircleShape).background(SurfaceHigh)) {
        val u = size.minDimension / 200f  // drawn on a 200 box, from x = 20
        withTransform({
            scale(u * breath, u * breath, Offset(0f, 0f))
            translate(-20f, 0f)
        }) {
            drawPath(SHELL, Color(0xFF2B7A55))
            drawPath(HEAD, Color(0xFF8FCF6A))
            drawPath(CHEEK, Color(0xFF6DB255))
            for (x in listOf(99f, 141f)) {
                drawCircle(Color.White, 13f, Offset(x, 120f))
                drawCircle(HAT_BLACK, 6.5f, Offset(x + 3f, 122f))
            }
            val line = Stroke(5f, cap = StrokeCap.Round)
            drawPath(BROWS, DARK, style = line)
            drawPath(SMILE, DARK, style = line)
            drawPath(HAT, HAT_BLACK)
            drawPath(BAND, Coral)
            drawOval(HAT_BLACK, Offset(54f, 67f), Size(132f, 22f))
        }
    }
}
