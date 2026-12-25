package io.github.garemat.crumpet.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.garemat.crumpet.assist.TranscribeService
import io.github.garemat.crumpet.data.Transcript
import io.github.garemat.crumpet.data.TranscriptRow
import io.github.garemat.crumpet.ui.TranscriptsViewModel
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Conversations the user asked him to write down. */
@Composable
fun TranscriptsScreen(vm: TranscriptsViewModel = viewModel()) {
    val open by vm.open.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose { } }
    val one = open
    if (one == null) All(vm) else {
        BackHandler { vm.close() }
        One(vm, one)
    }
}

@Composable
private fun All(vm: TranscriptsViewModel) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val said by vm.said.collectAsStateWithLifecycle()
    val now by TranscribeService.now.collectAsStateWithLifecycle()
    val problem by TranscribeService.problem.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Transcripts", style = MaterialTheme.typography.displaySmall, color = Ink)
            Spacer(Modifier.height(10.dp))
            RecordingCard()
            if (now == null) {
                Text(
                    "Say \"Hey Crumpet, transcribe this\", or start one here. Ask the people you're with first. It all stays on your PC, " +
                        "and the sound is deleted after two weeks.",
                    color = Muted,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { vm.start() },
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
                ) { Text("Start transcribing") }
            }
            (said ?: problem)?.let { Text(it, color = Lime) }
        }
        val got = rows
        if (got == null) item { Text("Can't reach Crumpet yet. This needs WireGuard on and your PC awake.", color = Muted) }
        else items(got.filter { it.state != "recording" }, key = { it.id }) { row -> Finished(row) { vm.show(row.id) } }
    }
}

/** Shown while the microphone is on, here and on Today. */
@Composable
fun RecordingCard() {
    val now by TranscribeService.now.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val going = now ?: return
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(going.id) { while (true) { time = System.currentTimeMillis(); delay(1_000) } }
    SoftCard(fill = Lime) {
        if (going.recording) {
            val s = ((time - going.since) / 1000).coerceAtLeast(0)
            Text("Transcribing, %d:%02d".format(s / 60, s % 60), color = OnBright, style = MaterialTheme.typography.titleMedium)
            Text("Say \"stop transcribing\" when you're done.", color = OnBright, fontSize = 14.sp)
            TextButton(
                onClick = { TranscribeService.stop(context) }, contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = OnBright),
            ) { Text("Stop") }
        } else Text("Sending the last of the recording", color = OnBright, style = MaterialTheme.typography.titleMedium)
    }
}

private fun day(started: String): String =
    runCatching { LocalDateTime.parse(started).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")) }.getOrDefault("")

private fun size(minutes: Float, people: Int): String {
    val m = minutes.roundToInt().coerceAtLeast(1)
    return "$m min, " + if (people == 1) "1 person" else "$people people"
}

@Composable
private fun Finished(row: TranscriptRow, onClick: () -> Unit) {
    SoftCard(onClick = if (row.state == "done") onClick else null) {
        Text(day(row.started), color = Muted, fontSize = 13.sp)
        Text(
            when (row.state) {
                "waiting" -> "Working out who said what"
                "failed" -> "I couldn't make this one out"
                else -> row.about.ifBlank { "Nothing I could make out" }
            },
            color = Ink, maxLines = 3, overflow = OverflowEllipsis,
        )
        if (row.state == "done") Text(size(row.minutes, row.people), color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun One(vm: TranscriptsViewModel, t: Transcript) {
    val said by vm.said.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var naming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(day(t.started), style = MaterialTheme.typography.titleLarge, color = Ink)
            Text(size(t.minutes, t.people), color = Muted)
            Row {
                TextButton(onClick = {
                    val text = listOf(t.summary, t.lines.joinToString("\n") { "${it.who}: ${it.text}" }).filter { it.isNotBlank() }.joinToString("\n\n")
                    context.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                }) { Text("Share", color = Green) }
                TextButton(onClick = { deleting = true }) { Text("Delete", color = Muted) }
            }
            said?.let { Text(it, color = Lime) }
            if (t.summary.isNotBlank()) SoftCard { Text(t.summary, color = Ink) }
        }
        items(t.lines) { line ->
            Column {
                Text(
                    "${line.who}  ${line.at.toInt() / 60}:%02d".format(line.at.toInt() % 60),
                    color = if (line.who == "You") Green else Muted, fontSize = 13.sp,
                    modifier = Modifier.clickable(onClickLabel = "Rename") { naming = line.who },
                )
                Text(line.text, color = Ink)
            }
        }
        item { Text("Tap a name to say who it is.", color = Muted, fontSize = 13.sp) }
    }
    naming?.let { old ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text("Who is $old?") },
            text = { TextField(name, { name = it }, singleLine = true, placeholder = { Text("Name") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.rename(old, name.trim()); naming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } },
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this transcript?") },
        text = { Text("The words and the sound both go, for good.") },
        confirmButton = { TextButton(onClick = { deleting = false; vm.delete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } },
    )
}
