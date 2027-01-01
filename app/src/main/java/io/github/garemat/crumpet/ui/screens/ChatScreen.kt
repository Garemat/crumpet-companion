package io.github.garemat.crumpet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.LiveChat
import io.github.garemat.crumpet.ui.Threads
import io.github.garemat.crumpet.ui.components.CrumpetAvatar
import io.github.garemat.crumpet.ui.components.PictureViewer
import io.github.garemat.crumpet.ui.components.Quoted
import io.github.garemat.crumpet.ui.components.ReplyingTo
import io.github.garemat.crumpet.ui.components.SwipeToReply
import io.github.garemat.crumpet.ui.components.crumpetMood
import io.github.garemat.crumpet.ui.components.find
import io.github.garemat.crumpet.ui.inlineMarkdown
import io.github.garemat.crumpet.ui.theme.Surface
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(vm: AppViewModel, onCard: () -> Unit = {}) {
    val lines by vm.chat.collectAsStateWithLifecycle()
    val hearing by vm.hearing.collectAsStateWithLifecycle()
    val chat = LiveChat.withHearing(lines, hearing)  // their words as they say them
    val thinking by vm.thinking.collectAsStateWithLifecycle()
    val activity by vm.activity.collectAsStateWithLifecycle()
    val connected by vm.connected.collectAsStateWithLifecycle()
    val voiceState by vm.voiceState.collectAsStateWithLifecycle()
    val voiceNote by vm.voiceNote.collectAsStateWithLifecycle()
    var looking by remember { mutableStateOf<ChatLine?>(null) }  // the picture being seen bigger
    looking?.let { line ->
        PictureViewer(
            line.imageUri.orEmpty(), line.text.ifBlank { "Picture" },
            onSave = if (line.fileId != null) ({ vm.saveToDownloads(line) }) else null, onClose = { looking = null },
        )
    }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var didInitialScroll by remember { mutableStateOf(false) }

    // Mark proactive pushes read while the chat is on screen (dismisses them on other devices).
    androidx.compose.runtime.DisposableEffect(Unit) {
        vm.setChatActive(true)
        onDispose { vm.setChatActive(false) }
    }

    LaunchedEffect(chat.size) {
        if (chat.isEmpty()) return@LaunchedEffect
        if (!didInitialScroll) {
            // First load (history just arrived): jump straight to the bottom — no slow
            // top-to-bottom animation through a long history.
            listState.scrollToItem(chat.size - 1)
            didInitialScroll = true
        } else {
            // New message during the session: a gentle animated scroll is nice here.
            listState.animateScrollToItem(chat.size - 1)
        }
    }

    // An answer grows as he says it, and so do their words: keep the end in view.
    val growing = chat.lastOrNull()?.takeIf { it.live != null && (it.fromCrumpet || it.live == LiveChat.HEARING) }?.text?.length
    LaunchedEffect(growing) {
        if (growing != null && didInitialScroll) listState.scrollToItem(chat.size - 1, 100_000)
    }

    val headerCtx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CrumpetAvatar(crumpetMood(vm), Modifier.size(44.dp), private = vm.private.collectAsStateWithLifecycle().value)
            Spacer(Modifier.width(11.dp))
            Column {
                Text("Crumpet", style = MaterialTheme.typography.titleLarge, color = Ink)
                Text(
                    when {
                        // Voice states first — a PTT turn is THIS device, right now.
                        voiceState == VoiceState.Recording -> "listening…"
                        voiceState == VoiceState.Thinking -> "thinking…"
                        voiceState == VoiceState.Speaking -> "speaking…"
                        voiceNote != null -> voiceNote!!
                        // A live milestone outranks the generic spinner — it's why the turn is long.
                        activity != null -> activity!!
                        thinking -> "thinking…"
                        connected -> "connected"
                        chat.isNotEmpty() -> "offline — showing recent history"
                        else -> "offline"
                    },
                    color = when {
                        voiceState == VoiceState.Recording -> Green
                        voiceState != VoiceState.Idle -> Green
                        voiceNote != null -> Muted
                        activity != null -> Green
                        connected -> Green
                        else -> Muted
                    },
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.weight(1f))
            // Full-screen face (goes PiP when you switch to Maps etc.) — the car/desk mode.
            IconButton(
                onClick = {
                    headerCtx.startActivity(
                        android.content.Intent(headerCtx, io.github.garemat.crumpet.ui.FaceActivity::class.java),
                    )
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(SurfaceHigh),
            ) { Icon(Icons.Filled.Fullscreen, "Full-screen Crumpet", tint = Green) }
        }

        val replying by vm.replying.collectAsStateWithLifecycle()
        val typing = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val scope = rememberCoroutineScope()
        var thread by remember { mutableStateOf<Long?>(null) }  // the one being looked at by itself
        fun reply(to: ChatLine) {
            vm.replyTo(to.asAbout())
            typing.requestFocus()
            keyboard?.show()
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(chat) { i, line ->
                SwipeToReply(line, onReply = ::reply) {
                    Bubble(line, Threads.quoted(chat, i), Threads.replies(chat, i), onFileTap = vm::saveToDownloads, onPicture = { looking = it }, onQuoted = { about ->
                        if (about.card.isNotEmpty()) return@Bubble onCard()
                        val at = chat.find(about)
                        // It may be further back than the chat goes, but its thread has it.
                        if (at >= 0) scope.launch { listState.animateScrollToItem(at) } else if (line.thread > 0) thread = line.thread
                    }, onThread = { thread = line.row })
                }
            }
        }
        thread?.let { first ->
            ThreadView(vm, first, onReply = { thread = null; reply(it) }, onPicture = { looking = it }, onClose = { thread = null })
        }

        // A file picked but not yet sent — staged so you can type a question first, then Send.
        var pending by remember { mutableStateOf<android.net.Uri?>(null) }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) pending = uri }

        fun send() {
            val p = pending
            when {
                p != null -> { vm.sendAttachment(p, input); pending = null; input = "" }
                input.isNotBlank() -> { vm.sendChat(input); input = "" }
            }
        }

        // Straight from a card in the Inbox: ready to type.
        LaunchedEffect(replying) {
            if (replying?.card.isNullOrEmpty()) return@LaunchedEffect
            typing.requestFocus()
            keyboard?.show()
        }
        replying?.let { ReplyingTo(it, onCancel = { vm.replyTo(null) }) }

        // Staged-attachment chip (above the input row): shows the file, ✕ to remove.
        pending?.let { uri ->
            Row(
                Modifier
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceHigh)
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = Green, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(fileLabel(ctx, uri), color = Ink, fontSize = 13.sp)
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = { pending = null }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Close, "Remove attachment", tint = Muted, modifier = Modifier.size(16.dp))
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { picker.launch(arrayOf("image/*", "application/pdf", "text/*")) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(SurfaceHigh),
            ) { Icon(Icons.Filled.Add, "Attach a photo or file", tint = Green) }
            Spacer(Modifier.width(8.dp))
            TextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(if (replying?.card?.isNotEmpty() == true) "What should he know?" else if (pending != null) "Ask about this" else "Message", color = Muted)
                },
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).focusRequester(typing),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = SurfaceHigh,
                    unfocusedContainerColor = SurfaceHigh,
                    focusedTextColor = Ink,
                    unfocusedTextColor = Ink,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Green,
                ),
                maxLines = 4,
            )
            Spacer(Modifier.width(8.dp))
            // The action button is Send when there's something typed/staged, otherwise the PTT
            // mic (tap = record, tap again = send the utterance). While recording it stays a
            // Stop button even if text is typed — the recorder must never be left running.
            val recording = voiceState == VoiceState.Recording
            val micMode = recording || (input.isBlank() && pending == null)
            val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
            ) { granted -> if (granted) vm.toggleVoice() }
            IconButton(
                onClick = {
                    if (!micMode) send()
                    else if (androidx.core.content.ContextCompat.checkSelfPermission(
                            ctx, android.Manifest.permission.RECORD_AUDIO,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) vm.toggleVoice()
                    else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (micMode) Coral else Green),
            ) {
                when {
                    !micMode -> Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = OnBright)
                    recording -> Icon(Icons.Filled.Stop, "Stop and send", tint = OnBright)
                    else -> Icon(Icons.Filled.Mic, "Talk to Crumpet", tint = OnBright)
                }
            }
        }
    }
}

private fun fileLabel(ctx: android.content.Context, uri: android.net.Uri): String {
    var name = "attachment"
    runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i)?.let { name = it }
        }
    }
    return if (name.length > 28) name.take(27) + "…" else name
}

@Composable
internal fun Bubble(
    line: ChatLine, quoted: About? = null, replies: Int = 0, onFileTap: (ChatLine) -> Unit = {}, onPicture: (ChatLine) -> Unit = {},
    onQuoted: (About) -> Unit = {}, onThread: () -> Unit = {},
) = Column(Modifier.fillMaxWidth(), horizontalAlignment = if (line.fromCrumpet) Alignment.Start else Alignment.End) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (line.fromCrumpet) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.Bottom,
    ) {
        val ink = if (line.fromCrumpet) Ink else OnBright
        val quiet = if (line.fromCrumpet) Muted else OnBright
        Box(
            Modifier
                .alpha(if (line.live == LiveChat.HEARING) .7f else 1f)
                .widthIn(max = 300.dp)
                .clip(
                    RoundedCornerShape(
                        20.dp, 20.dp,
                        if (line.fromCrumpet) 20.dp else 4.dp,
                        if (line.fromCrumpet) 4.dp else 20.dp,
                    ),
                )
                .background(if (line.fromCrumpet) Surface else Green)
                .padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Column {
                quoted?.let {
                    Quoted(it, ink, onTap = { onQuoted(it) })
                    Spacer(Modifier.height(8.dp))
                }
                line.imageUri?.let { path ->
                    coil.compose.AsyncImage(
                        model = java.io.File(path),
                        contentDescription = if (line.fromCrumpet) "Image from Crumpet" else "Sent image",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier
                            .widthIn(max = 220.dp)
                            .heightIn(max = 260.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = "See it bigger") { onPicture(line) },
                    )
                    if (line.text.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                // A non-image file from Crumpet (patch, csv, …): a tappable save chip.
                if (line.fileId != null && line.imageUri == null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceHigh)
                            .clickable { onFileTap(line) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.AttachFile, null, tint = Ink, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Column {
                            Text(
                                line.fileName ?: "file",
                                color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            )
                            Text("tap to save to Downloads", color = Muted, fontSize = 13.sp)
                        }
                    }
                    if (line.text.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                if (line.text.isNotBlank()) {
                    // Rendered, not raw: Crumpet bolds/bullets his replies and the
                    // asterisks used to show as text. Inline-only markdown.
                    Text(inlineMarkdown(line.text), color = ink)
                }
                // Light source label on the user's lines from OTHER channels ("via discord",
                // "via voice:desk") — the one thread shows where each turn happened.
                if (!line.fromCrumpet && line.source != null && line.source != "app") {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "via ${line.source}",
                        color = quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                if (line.pending) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "queued — sends when connected",
                        color = quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
    if (replies > 0) {
        Text(
            if (replies == 1) "1 reply" else "$replies replies",
            color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "See just these", onClick = onThread)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}
