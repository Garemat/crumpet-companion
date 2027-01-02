package io.github.garemat.crumpet.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.InboxButton
import io.github.garemat.crumpet.data.InboxCard
import io.github.garemat.crumpet.push.SpotifyWake
import io.github.garemat.crumpet.ui.InboxViewModel
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import io.github.garemat.crumpet.ui.theme.SurfaceHigh

/** Things Crumpet won't do without a yes. He decides what's on a card and which buttons it has; this only draws it. */
@Composable
fun InboxScreen(vm: InboxViewModel, onReply: (About) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val said by vm.said.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val fetched by vm.fetched.collectAsStateWithLifecycle()
    var writing by remember { mutableStateOf<Pair<InboxCard, InboxButton>?>(null) }
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { vm.clearSaid() }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Inbox", style = MaterialTheme.typography.displaySmall, color = Ink)
        said?.let { Text(it, color = Lime) }
        val now = state
        when {
            now == null -> Text("Can't reach Crumpet yet. This needs WireGuard on and your PC awake.", color = Muted)
            now.items.isEmpty() -> Text(
                "Nothing needs you. Emails, and anything he's not sure about, wait here for a yes or no.", color = Muted,
            )
        }
        now?.items?.forEach { card ->
            key(card.id) {
                Card(card, working = busy == card.id, fetched = fetched, enabled = busy == null, onPlay = { vm.play(card) }) { button ->
                    val link = button.link
                    when {
                        button.app != null -> vm.install(card, button.app)
                        link != null -> if (link.startsWith("https://discord.com/") || SpotifyWake.isPage(link)) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                                .onFailure { vm.cantOpen() }
                        } else vm.cantOpen()
                        button.chat -> onReply(About(card.title, card = card.id, action = button.action))
                        button.input != null -> writing = card to button
                        else -> vm.press(card, button)
                    }
                }
            }
        }
        now?.switches?.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(s.label, color = Ink, style = MaterialTheme.typography.titleMedium)
                    Text(s.about, color = Muted, fontSize = 14.sp)
                }
                Switch(
                    checked = s.on, enabled = busy == null, onCheckedChange = { vm.flip(s.id, it) },
                    colors = switchColors(),
                )
            }
        }
    }

    writing?.let { (card, button) ->
        Write(button, onDismiss = { writing = null }) { words ->
            writing = null
            vm.press(card, button, words)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card(card: InboxCard, working: Boolean, fetched: Float?, enabled: Boolean, onPlay: () -> Unit, onPress: (InboxButton) -> Unit) {
    SoftCard {
        Text(card.title, color = Ink, style = MaterialTheme.typography.titleMedium)
        if (card.who.isNotBlank()) Text(card.who, color = Muted, fontSize = 14.sp)
        if (card.about.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(card.about, color = Ink)
        }
        if (card.sound) TextButton(onPlay) { Text("\u25B6  Play it", color = Green) }
        if (card.theirs.isNotBlank()) Words("They wrote", card.theirs, clip = true)
        // Never cut short: this is what goes out if the answer is yes.
        if (card.his.isNotBlank()) Words("Crumpet", card.his, clip = false)
        if (card.why.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text("Why he's asking: ${card.why}", color = Muted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(14.dp))
        if (working && fetched != null && fetched > 0f) {
            LinearProgressIndicator({ fetched }, Modifier.fillMaxWidth(), color = Green, trackColor = SurfaceHigh)
        } else if (working) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Green, trackColor = SurfaceHigh)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            card.buttons.forEach { b ->
                if (b.main) {
                    Button(
                        onClick = { onPress(b) }, enabled = enabled,
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
                    ) { Text(b.label) }
                } else TextButton(onClick = { onPress(b) }, enabled = enabled) { Text(b.label, color = if (enabled) Green else Muted) }
            }
        }
    }
}

@Composable
private fun Words(from: String, text: String, clip: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    Text(from, color = Muted, fontSize = 13.sp)
    Spacer(Modifier.height(4.dp))
    Text(
        text, color = Ink, fontSize = 15.sp,
        maxLines = if (clip && !open) 6 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceHigh)
            .then(if (clip) Modifier.clickable(onClickLabel = "Show all of it") { open = !open } else Modifier)
            .padding(12.dp),
    )
}

@Composable
private fun Write(button: InboxButton, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var words by rememberSaveable { mutableStateOf(button.input.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(button.label) },
        text = {
            TextField(
                words, { words = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 12,
                placeholder = { Text(button.hint) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onDone(words) }, enabled = words.isNotBlank()) { Text("Done", color = Green) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}
