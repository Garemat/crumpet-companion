package io.github.garemat.crumpet.ui.screens

import io.github.garemat.crumpet.assist.TranscribeService
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.components.CrumpetAvatar
import io.github.garemat.crumpet.ui.components.crumpetMood
import io.github.garemat.crumpet.ui.components.AlarmsCard
import io.github.garemat.crumpet.ui.components.UpdateRow
import io.github.garemat.crumpet.ui.inlineMarkdown
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

internal fun greeting(hour: Int) = when (hour) {
    in 0..4 -> "Still up?"
    in 5..11 -> "Morning."
    in 12..17 -> "Afternoon."
    else -> "Evening."
}

/** The day at a glance. Everything on it opens the screen it comes from. [top]: how often its tab has been tapped while it was showing. */
@Composable
fun TodayScreen(
    vm: AppViewModel, onChat: () -> Unit, onCalendar: () -> Unit, onHealth: () -> Unit, onSettings: () -> Unit,
    waiting: Int, onInbox: () -> Unit, onTranscripts: () -> Unit, onMemory: () -> Unit, top: Int = 0,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val agenda by vm.agenda.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val activity by vm.activity.collectAsStateWithLifecycle()

    val greeting = greeting(LocalTime.now().hour)
    val scroll = rememberScrollState()
    LaunchedEffect(top) { if (top > 0) scroll.animateScrollTo(0) }
    val lately = chat.lastOrNull { it.fromCrumpet && it.text.isNotBlank() }?.text

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(greeting, style = MaterialTheme.typography.displayLarge, color = Ink)
                Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM")), color = Muted)
            }
            CrumpetAvatar(
                crumpetMood(vm),
                Modifier.size(52.dp).clip(CircleShape).clickable(onClickLabel = "Open settings", onClick = onSettings)
                    .semantics { contentDescription = "Settings" },
                private = vm.private.collectAsStateWithLifecycle().value,
            )
        }

        if (TranscribeService.now.collectAsStateWithLifecycle().value != null) {
            Spacer(Modifier.height(14.dp))
            RecordingCard()
        }

        // Live "currently working on X" strip — visible even when the long turn was started
        // from another body (Discord/voice); tap through to chat to watch it land.
        activity?.let { act ->
            Spacer(Modifier.height(14.dp))
            SoftCard(onClick = onChat) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Working on", color = Muted, fontSize = 13.sp)
                        Text(act, color = Green, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }

        val update by vm.update.collectAsStateWithLifecycle()
        if (update != null) {
            Spacer(Modifier.height(14.dp))
            SoftCard { UpdateRow(vm) }
        }

        if (waiting > 0) {
            Spacer(Modifier.height(20.dp))
            SoftCard(fill = Lime, onClick = onInbox) {
                Text(
                    if (waiting == 1) "1 thing needs a yes or no from you" else "$waiting things need a yes or no from you",
                    color = OnBright, style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        SoftCard(onClick = onChat) {
            Text(
                lately?.let(::inlineMarkdown) ?: AnnotatedString("Nothing new. Ask me something."),
                color = Ink, maxLines = 5, overflow = TextOverflow.Ellipsis,
            )
        }

        AlarmsCard()

        Spacer(Modifier.height(28.dp))
        SectionTitle("Next up")
        Spacer(Modifier.height(4.dp))
        Column(Modifier.fillMaxWidth().clickable(onClick = onCalendar)) {
            if (agenda.isEmpty()) Text("Nothing on the calendar.", color = Muted, modifier = Modifier.padding(vertical = 12.dp))
            agenda.take(4).forEachIndexed { i, item ->
                if (i > 0) HorizontalDivider(color = SurfaceHigh)
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text(
                        whenIs(item.startMillis, item.allDay), color = Green,
                        fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(104.dp),
                    )
                    Text(item.title, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        SectionTitle("Health")
        Spacer(Modifier.height(10.dp))
        SoftCard(onClick = onHealth) {
            Row {
                Stat(snapshot.sleepMinutes?.let { "${it / 60}h ${it % 60}m" }, "asleep", Modifier.weight(1f))
                Stat(snapshot.steps?.let { "%,d".format(it) }, "steps", Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row {
                Stat(snapshot.calories?.let { "%,d".format(it) }, "kcal eaten", Modifier.weight(1f))
                Stat(snapshot.protein?.let { "${it}g" }, "protein", Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(28.dp))
        SectionTitle("Memory")
        Spacer(Modifier.height(10.dp))
        SoftCard(onClick = onMemory) { Text("See what he knows about you, and put it right.", color = Ink) }

        Spacer(Modifier.height(28.dp))
        SectionTitle("Transcripts")
        Spacer(Modifier.height(10.dp))
        SoftCard(onClick = onTranscripts) { Text("Have a conversation written down, with who said what.", color = Ink) }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Stat(value: String?, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value ?: "–", style = MaterialTheme.typography.titleLarge, color = if (value == null) Muted else Ink)
        Text(label, color = Muted, fontSize = 14.sp)
    }
}

/** "9:00" today, "Sat 12:30" on another day this week, "2 Jan" after that. */
private fun whenIs(millis: Long, allDay: Boolean): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val time = if (allDay) "" else at.format(DateTimeFormatter.ofPattern("H:mm"))
    val days = ChronoUnit.DAYS.between(LocalDate.now(), at.toLocalDate())
    return when {
        days <= 0 -> time.ifEmpty { "Today" }
        days < 7 -> "${at.format(DateTimeFormatter.ofPattern("EEE"))} $time".trim()
        else -> at.format(DateTimeFormatter.ofPattern("d MMM"))
    }
}
