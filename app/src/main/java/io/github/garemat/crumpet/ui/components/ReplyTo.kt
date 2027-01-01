package io.github.garemat.crumpet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pull a message towards the middle and let go to reply to it: his to the right, the user's own to the left. */
@Composable
fun SwipeToReply(line: ChatLine, onReply: (ChatLine) -> Unit, content: @Composable () -> Unit) {
    if (!line.canReply) return content()
    val way = if (line.fromCrumpet) 1f else -1f
    val far = with(LocalDensity.current) { 64.dp.toPx() }
    val pulled = remember(line) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier
            .fillMaxWidth()
            .semantics { customActions = listOf(CustomAccessibilityAction("Reply") { onReply(line); true }) }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { by ->
                    val to = ((pulled.value * way + by * way).coerceIn(0f, far * 1.25f)) * way
                    if (abs(to) >= far && abs(pulled.value) < far) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch { pulled.snapTo(to) }
                },
                onDragStopped = {
                    if (abs(pulled.value) >= far) onReply(line)
                    scope.launch { pulled.animateTo(0f) }
                },
            ),
    ) {
        if (pulled.value != 0f) {
            Icon(
                Icons.AutoMirrored.Filled.Reply, null, tint = Green,
                modifier = Modifier
                    .align(if (line.fromCrumpet) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 12.dp)
                    .size(24.dp)
                    .alpha((abs(pulled.value) / far).coerceIn(0f, 1f)),
            )
        }
        Box(Modifier.offset { IntOffset(pulled.value.roundToInt(), 0) }) { content() }
    }
}

private fun About.shown() = text.ifBlank { if (file.isNotEmpty()) "File" else "Picture" }

/** Above the text box: what the next message replies to. */
@Composable
fun ReplyingTo(about: About, onCancel: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceHigh)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.Reply, null, tint = Green, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (about.card.isNotEmpty()) "About this card" else if (about.mine) "Replying to yourself" else "Replying to Crumpet", color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(about.shown().replace("**", ""), color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onCancel, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.Close, "Don't reply to it", tint = Muted, modifier = Modifier.size(18.dp))
        }
    }
}

/** In the bubble: what it replied to. A tap goes there. */
@Composable
fun Quoted(about: About, ink: Color, onTap: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = .16f))
            .clickable(onClickLabel = "Go to that message", onClick = onTap)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(if (about.card.isNotEmpty()) "Inbox card" else if (about.mine) "You" else "Crumpet", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(about.shown().replace("**", ""), color = ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Where the message [about] points at is in the chat, or -1 if it has scrolled out of what's kept. */
fun List<ChatLine>.find(about: About): Int = if (about.card.isNotEmpty()) -1 else indices
    .filter { i -> val x = this[i]; x.fromCrumpet != about.mine && (if (about.file.isNotEmpty()) x.fileId == about.file else if (about.cut) x.text.startsWith(about.text) else x.text == about.text) }
    .minByOrNull { i -> abs((if (this[i].at > 0) this[i].at else this[i].id) - about.at) } ?: -1
