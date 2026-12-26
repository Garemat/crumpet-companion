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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.garemat.crumpet.data.MemoryMap
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ground
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import kotlinx.coroutines.launch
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

/** All of the sheet, in the middle. */
internal fun fit(w: Float, h: Float, mapW: Float, mapH: Float): View {
    val s = minOf(w / mapW, h / mapH)
    return View(s, (w - mapW * s) / 2, (h - mapH * s) / 2)
}

/** Kept to between "all of it" and close up, and never dragged right off the screen. */
internal fun kept(v: View, w: Float, h: Float, mapW: Float, mapH: Float): View {
    fun side(at: Float, room: Float, size: Float) = if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)
    return View(v.scale, side(v.x, w, mapW * v.scale), side(v.y, h, mapH * v.scale))
}

/** The topics in this group, or in a group inside it. A topic is just itself. */
fun MemoryMap.within(name: String): Set<String> {
    val rings = mutableSetOf(name)
    while (rings.addAll(groups.filter { it.parent in rings }.map { it.name })) Unit
    return topics.filter { it.name == name || it.parent in rings }.map { it.name }.toSet()
}

/** The topics as bubbles, joined where they share notes. The brain says where each one goes; this draws it, and can be dragged and pinched.
 *  [lit] = topics to show; the rest fade. Null = all of them. */
@Composable
fun TopicMap(map: MemoryMap, chosen: String?, lit: Set<String>?, onChoose: (String?) -> Unit, modifier: Modifier = Modifier) {
    val measure = rememberTextMeasurer(256)
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = Ink)
    val heading = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp)
    val topics = map.topics
    val beside = remember(map, chosen) {
        val at = if (chosen == null) emptySet() else map.within(chosen).let { inside -> topics.indices.filter { topics[it].name in inside }.toSet() }
        // A topic on its own shows what it's joined to; a group is enough by itself.
        if (at.size > 1) at else at + map.lines.mapNotNull { if (it.a in at) it.b else if (it.b in at) it.a else null }
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val whole = remember(w, h, map.width, map.height) { fit(w, h, map.width, map.height) }
        var view by remember { mutableStateOf(whole) }
        val slide = remember { Animatable(1f) }
        val scope = rememberCoroutineScope()
        // When the notes open below, there's less room: go to the topic they're for, or back out to all of it.
        LaunchedEffect(chosen, whole) {
            val from = view
            val ring = map.groups.firstOrNull { it.name == chosen }
            val t = ring ?: topics.firstOrNull { it.name == chosen }
            val scale = when {
                t == null -> whole.scale
                ring != null -> (minOf(w, h) / (ring.r * 2.3f)).coerceIn(whole.scale, whole.scale * 4f)
                else -> max(whole.scale * 2f, view.scale).coerceAtMost(whole.scale * 4f)
            }
            val to = if (t == null) whole else kept(View(scale, w / 2 - t.x * scale, h / 2 - t.y * scale), w, h, map.width, map.height)
            slide.snapTo(0f)
            slide.animateTo(1f) {
                view = View(from.scale + (to.scale - from.scale) * value, from.x + (to.x - from.x) * value, from.y + (to.y - from.y) * value)
            }
        }
        val now by rememberUpdatedState(onChoose)
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "Map of ${topics.size} topics" }
                .pointerInput(whole) {
                    detectTransformGestures { mid, pan, zoom, _ ->
                        scope.launch { slide.stop() }
                        val s = (view.scale * zoom).coerceIn(whole.scale, whole.scale * 5f)
                        val k = s / view.scale
                        view = kept(View(s, mid.x - (mid.x - view.x) * k + pan.x, mid.y - (mid.y - view.y) * k + pan.y), w, h, map.width, map.height)
                    }
                }
                .pointerInput(map) {
                    detectTapGestures { at ->
                        // A finger is bigger than the smallest bubbles.
                        now(topics.map { it to (view.on(it.x, it.y) - at).getDistance() - it.r * view.scale }
                            .filter { it.second < 10.dp.toPx() }.minByOrNull { it.second }?.first?.name
                            ?: map.groups.filter { (view.on(it.x, it.y) - at).getDistance() < it.r * view.scale }.minByOrNull { it.r }?.name)
                    }
                },
        ) {
            fun strong(i: Int) = if (chosen != null) i in beside else lit == null || topics[i].name in lit
            map.groups.sortedByDescending { it.r }.forEach { g ->
                val at = view.on(g.x, g.y)
                val on = chosen == g.name
                drawCircle(topicColour(g.group), g.r * view.scale, at, alpha = if (on) .16f else .08f)
                drawCircle(if (on) Ink else topicColour(g.group), g.r * view.scale, at, alpha = if (on) .9f else .3f, style = Stroke(1.5.dp.toPx()))
            }
            map.lines.forEach { l ->
                val a = topics.getOrNull(l.a) ?: return@forEach
                val b = topics.getOrNull(l.b) ?: return@forEach
                val picked = chosen != null && if (beside.size > 1 && map.groups.any { it.name == chosen }) l.a in beside && l.b in beside
                    else a.name == chosen || b.name == chosen
                drawLine(
                    if (picked) Ink else Muted, view.on(a.x, a.y), view.on(b.x, b.y),
                    strokeWidth = (1 + l.weight.coerceAtMost(4f) * .5f).dp.toPx(),
                    alpha = if (picked) .7f else if (chosen == null && strong(l.a) && strong(l.b)) .3f else .1f,
                )
            }
            topics.forEachIndexed { i, t ->
                val at = view.on(t.x, t.y)
                drawCircle(Ground, t.r * view.scale, at)
                drawCircle(topicColour(t.group), t.r * view.scale, at, alpha = if (strong(i)) 1f else .2f)
                if (t.name == chosen) drawCircle(Ink, t.r * view.scale + 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
            // Names, most important first, under or over their bubble if that's clear. More of them fit as it's zoomed in.
            val bubbles = topics.map { Rect(view.on(it.x, it.y), it.r * view.scale) }
            val taken = mutableListOf<Rect>()
            // Groups first: from far off, they're what the map is made of. On the ring's top edge (or inside it, if that's off the screen), else the bottom.
            map.groups.sortedByDescending { it.r }.forEach { g ->
                val words = measure.measure(g.name, heading, maxLines = 1)
                val at = view.on(g.x, g.y)
                val top = at.y - g.r * view.scale
                if (at.x + g.r * view.scale < 0 || at.x - g.r * view.scale > w || top > h || at.y + g.r * view.scale < 0) return@forEach
                fun edge(y: Float) = Rect(Offset((at.x - words.size.width / 2).coerceIn(0f, max(0f, w - words.size.width)), y),
                    Size(words.size.width.toFloat(), words.size.height.toFloat()))
                val box = listOf(edge(max(0f, top - words.size.height / 2)), edge(at.y + g.r * view.scale - words.size.height / 2))
                    .firstOrNull { b -> taken.none { it.overlaps(b) } } ?: return@forEach
                taken += box
                drawText(words, Ground, box.topLeft, drawStyle = Stroke(9f))
                drawText(words, if (g.group < 0) Ink else topicColour(g.group), box.topLeft, drawStyle = Fill)
            }
            topics.indices.filter(::strong).sortedByDescending { (if (topics[it].name == chosen) 1e6f else 0f) + topics[it].r }.forEachIndexed { rank, i ->
                val t = topics[i]
                val words = measure.measure(t.name, style, maxLines = 1)
                val at = view.on(t.x, t.y)
                val left = (at.x - words.size.width / 2).coerceIn(0f, max(0f, w - words.size.width))
                val under = Rect(Offset(left, bubbles[i].bottom + 2.dp.toPx()), Size(words.size.width.toFloat(), words.size.height.toFloat()))
                val over = under.translate(0f, bubbles[i].top - under.bottom - 2.dp.toPx())
                if (at.x < 0 || at.x > w || at.y < 0 || at.y > h) return@forEachIndexed
                fun clear(r: Rect) = taken.none { it.overlaps(r) } && bubbles.indices.none { it != i && bubbles[it].overlaps(r.deflate(3.dp.toPx())) }
                val box = listOf(under, over).firstOrNull(::clear)
                    ?: under.takeIf { rank < 10 && taken.none { it.overlaps(under) } }  // the big ones always say what they are
                    ?: return@forEachIndexed
                taken += box
                drawText(words, Ground, box.topLeft, drawStyle = Stroke(5f))  // an edge, so it reads over a line
                drawText(words, Ink, box.topLeft, drawStyle = Fill)
            }
        }
    }
}
