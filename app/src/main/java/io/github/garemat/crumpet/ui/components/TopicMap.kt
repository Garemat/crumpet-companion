package io.github.garemat.crumpet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.garemat.crumpet.data.MemorySheet
import io.github.garemat.crumpet.data.MemoryTopic
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ground
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import kotlin.math.max

private val GROUPS = listOf(
    Green, Lime, Coral, Color(0xFF7FB3E6), Color(0xFFE8B04B), Color(0xFFC792D8), Color(0xFF58C7C2), Color(0xFFE58FA3),
)
private val Loner = Color(0xFF5B7266)

fun topicColour(group: Int): Color = GROUPS.getOrElse(group) { Loner }

/** Where the sheet is: how big it's drawn, and where its corner sits. */
internal data class View(val scale: Float, val x: Float, val y: Float) {
    fun on(px: Float, py: Float) = Offset(px * scale + x, py * scale + y)
}

/** All of the sheet, in the middle, and no bigger than [most]: a page with two topics on it needn't fill the screen. */
internal fun fit(w: Float, h: Float, mapW: Float, mapH: Float, most: Float = Float.MAX_VALUE): View {
    val s = minOf(w / mapW, h / mapH, most)
    return View(s, (w - mapW * s) / 2, (h - mapH * s) / 2)
}

/** Kept to between "all of it" and close up, and never dragged right off the screen. */
internal fun kept(v: View, w: Float, h: Float, mapW: Float, mapH: Float): View {
    fun side(at: Float, room: Float, size: Float) = if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)
    return View(v.scale, side(v.x, w, mapW * v.scale), side(v.y, h, mapH * v.scale))
}

/** One page of what he knows: topics as bubbles, joined where they share notes, and groups that open. The brain says where each goes; this
 *  draws it, and can be dragged and pinched. [lit] = topics to show; the rest fade. Null = all of them. */
@Composable
fun TopicMap(sheet: MemorySheet, chosen: String?, lit: Set<String>?, onChoose: (MemoryTopic?) -> Unit, modifier: Modifier = Modifier) {
    val measure = rememberTextMeasurer(256)
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = Ink)
    val heading = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, color = Ink)
    val topics = sheet.topics
    val beside = remember(sheet, chosen) {
        val at = topics.indexOfFirst { it.name == chosen && !it.opens }
        sheet.lines.mapNotNull { if (it.a == at) it.b else if (it.b == at) it.a else null }.toSet() + at
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val most = with(LocalDensity.current) { 1.15f.dp.toPx() }
        val whole = remember(w, h, sheet.width, sheet.height) { fit(w, h, sheet.width, sheet.height, most) }
        var view by remember(sheet.name, whole) { mutableStateOf(whole) }
        // A group's page grows out of the middle as it opens.
        val opening = remember(sheet.name) { Animatable(.6f) }
        LaunchedEffect(sheet.name) { opening.animateTo(1f) }
        val now by rememberUpdatedState(onChoose)
        Canvas(
            Modifier.fillMaxSize()
                .graphicsLayer { scaleX = opening.value; scaleY = opening.value; alpha = (opening.value - .5f) * 2 }
                .semantics { contentDescription = "Map of ${topics.size} topics" }
                .pointerInput(sheet.name, whole) {
                    detectTransformGestures { mid, pan, zoom, _ ->
                        val s = (view.scale * zoom).coerceIn(whole.scale, whole.scale * 5f)
                        val k = s / view.scale
                        view = kept(View(s, mid.x - (mid.x - view.x) * k + pan.x, mid.y - (mid.y - view.y) * k + pan.y), w, h, sheet.width, sheet.height)
                    }
                }
                .pointerInput(sheet, whole) {
                    detectTapGestures { at ->
                        // A finger is bigger than the smallest bubbles.
                        now(topics.map { it to (view.on(it.x, it.y) - at).getDistance() - it.r * view.scale }
                            .filter { it.second < 14.dp.toPx() }.minByOrNull { it.second }?.first)
                    }
                },
        ) {
            fun strong(i: Int) = if (chosen != null) i in beside else lit == null || topics[i].holds.any { it in lit }
            sheet.lines.forEach { l ->
                val a = topics.getOrNull(l.a) ?: return@forEach
                val b = topics.getOrNull(l.b) ?: return@forEach
                val picked = chosen != null && l.a in beside && l.b in beside && (a.name == chosen || b.name == chosen)
                drawLine(
                    if (picked) Ink else Muted, view.on(a.x, a.y), view.on(b.x, b.y),
                    strokeWidth = (1 + l.weight.coerceAtMost(4f) * .5f).dp.toPx(),
                    alpha = if (picked) .7f else if (chosen == null && strong(l.a) && strong(l.b)) .3f else .1f,
                )
            }
            topics.forEachIndexed { i, t ->
                val at = view.on(t.x, t.y)
                val r = t.r * view.scale
                val faint = if (strong(i)) 1f else .2f
                drawCircle(Ground, r, at)
                if (t.opens) {  // a ring with a number in it: there's more inside
                    drawCircle(topicColour(t.group), r, at, alpha = .22f * faint)
                    drawCircle(topicColour(t.group), r, at, alpha = faint, style = Stroke(2.dp.toPx()))
                    val many = measure.measure("${t.notes}", heading)
                    drawText(many, Ink, at - Offset(many.size.width / 2f, many.size.height / 2f), alpha = faint)
                } else drawCircle(topicColour(t.group), r, at, alpha = faint)
                if (!t.opens && t.name == chosen) drawCircle(Ink, r + 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
            // Names, most important first, under or over their bubble if that's clear. More of them fit as it's zoomed in.
            val bubbles = topics.map { Rect(view.on(it.x, it.y), it.r * view.scale) }
            val taken = mutableListOf<Rect>()
            val order = topics.indices.sortedByDescending {
                (if (topics[it].opens) 2e6f else if (topics[it].name == chosen) 1e6f else if (strong(it)) 1e5f else 0f) + topics[it].r
            }
            order.forEachIndexed { rank, i ->
                val t = topics[i]
                val words = measure.measure(t.name, if (t.opens) heading else style, maxLines = 1)
                val at = view.on(t.x, t.y)
                val left = (at.x - words.size.width / 2).coerceIn(0f, max(0f, w - words.size.width))
                val under = Rect(Offset(left, bubbles[i].bottom + 2.dp.toPx()), Size(words.size.width.toFloat(), words.size.height.toFloat()))
                val over = under.translate(0f, bubbles[i].top - under.bottom - 2.dp.toPx())
                if (at.x < 0 || at.x > w || at.y < 0 || at.y > h) return@forEachIndexed
                fun clear(r: Rect) = taken.none { it.overlaps(r) } && bubbles.indices.none { it != i && bubbles[it].overlaps(r.deflate(3.dp.toPx())) }
                val box = listOf(under, over).firstOrNull(::clear)
                    ?: under.takeIf { (t.opens || rank < 10) && taken.none { it.overlaps(under) } }  // the big ones always say what they are
                    ?: return@forEachIndexed
                taken += box
                drawText(words, Ground, box.topLeft, drawStyle = Stroke(5f))  // an edge, so it reads over a line
                drawText(words, Ink, box.topLeft, alpha = if (strong(i)) 1f else .45f, drawStyle = Fill)
            }
        }
    }
}
