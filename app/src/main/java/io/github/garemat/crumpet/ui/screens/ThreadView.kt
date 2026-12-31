package io.github.garemat.crumpet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.Threads
import io.github.garemat.crumpet.ui.components.SwipeToReply
import io.github.garemat.crumpet.ui.components.find
import io.github.garemat.crumpet.ui.theme.Ground
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import kotlinx.coroutines.launch

/** One thread by itself, all of it, however far back it began. [onReply] goes back to the chat to write. */
@Composable
fun ThreadView(vm: AppViewModel, first: Long, onReply: (ChatLine) -> Unit, onPicture: (ChatLine) -> Unit, onClose: () -> Unit) {
    val chat by vm.chat.collectAsStateWithLifecycle()
    val here = Threads.here(chat, first)
    var all by remember { mutableStateOf<List<HistMsg>?>(null) }
    var unreachable by remember { mutableStateOf(false) }
    LaunchedEffect(first) {
        all = vm.thread(first)
        unreachable = all == null
    }
    val lines = all?.let { Threads.whole(it, here) { ts -> vm.parseTs(ts) ?: 0L } } ?: here
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.scrollToItem(lines.size - 1) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Ground).safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Thread", style = MaterialTheme.typography.titleLarge, color = Ink, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Back to the chat", tint = Muted) }
            }
            if (unreachable) Text("Can't reach Crumpet, so this may not be all of it.", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp))
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(lines) { i, line ->
                    SwipeToReply(line, onReply = onReply) {
                        Bubble(line, Threads.quoted(lines, i), onFileTap = vm::saveToDownloads, onPicture = onPicture, onQuoted = { about ->
                            lines.find(about).takeIf { it >= 0 }?.let { scope.launch { listState.animateScrollToItem(it) } }
                        })
                    }
                }
            }
        }
    }
}
