package io.github.garemat.crumpet.ui.screens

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
import io.github.garemat.crumpet.ui.inlineMarkdown
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** The day at a glance. Everything on it opens the screen it comes from. */
@Composable
fun TodayScreen(
    vm: AppViewModel, onChat: () -> Unit, onCalendar: () -> Unit, onHealth: () -> Unit, onSettings: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val agenda by vm.agenda.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val activity by vm.activity.collectAsStateWithLifecycle()

    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Morning."
        in 12..17 -> "Afternoon."
        else -> "Evening."
    }
    val lately = chat.lastOrNull { it.fromCrumpet && it.text.isNotBlank() }?.text

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(greeting, style = MaterialTheme.typography.displayLarge, color = Ink)
                Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM")), color = Muted)
            }
            CrumpetAvatar(
                Modifier.size(52.dp).clip(CircleShape).clickable(onClickLabel = "Open settings", onClick = onSettings)
                    .semantics { contentDescription = "Settings" },
                active = activity != null,
            )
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
        val progress by vm.downloadProgress.collectAsStateWithLifecycle()
        val updateError by vm.updateError.collectAsStateWithLifecycle()
        val ctx = androidx.compose.ui.platform.LocalContext.current
        update?.let { up ->
            Spacer(Modifier.height(14.dp))
            SoftCard(fill = io.github.garemat.crumpet.ui.theme.SurfaceHigh) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Update available", color = Green, style = MaterialTheme.typography.titleMedium)
                        Text("v${up.version} — you're on v${vm.currentVersion}", color = Muted, fontSize = 13.sp)
                    }
                    if (progress == null) {
                        androidx.compose.material3.TextButton(onClick = { vm.downloadAndInstall(ctx) }) {
                            Text("Update", color = Green, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Text("${((progress ?: 0f) * 100).toInt()}%", color = Green, fontWeight = FontWeight.Bold)
                    }
                }
                if (progress != null) {
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress ?: 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Green,
                    )
                }
                updateError?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, color = Coral, fontSize = 13.sp)
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        SoftCard(onClick = onChat) {
            Text(
                lately?.let(::inlineMarkdown) ?: AnnotatedString("Nothing new. Ask me something."),
                color = Ink, maxLines = 5, overflow = TextOverflow.Ellipsis,
            )
        }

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
