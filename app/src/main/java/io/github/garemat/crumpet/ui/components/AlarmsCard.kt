package io.github.garemat.crumpet.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.garemat.crumpet.alarm.Alarm
import io.github.garemat.crumpet.alarm.AlarmNotes
import io.github.garemat.crumpet.alarm.AlarmStore
import io.github.garemat.crumpet.net.Net
import io.github.garemat.crumpet.ui.screens.SectionTitle
import io.github.garemat.crumpet.ui.screens.SoftCard
import io.github.garemat.crumpet.ui.screens.switchColors
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What's going to ring, and a switch for each. Not there when nothing is. It works from the phone's own copy, connected or not. */
@Composable
fun AlarmsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var flips by remember { mutableIntStateOf(0) }
    val alarms by produceState(emptyList<Alarm>(), flips) {
        while (true) {  // the brain, a snooze and the ringing itself all change it
            value = withContext(Dispatchers.IO) { runCatching { AlarmStore.coming(context) }.getOrDefault(emptyList()) }
            delay(3_000)
        }
    }
    if (alarms.isEmpty()) return
    Column {
        Spacer(Modifier.height(28.dp))
        SectionTitle("Alarms")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            alarms.forEach { alarm ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(AlarmNotes.time(context, alarm.at), style = MaterialTheme.typography.headlineMedium, color = if (alarm.off) Muted else Ink)
                            Text("  " + day(alarm.at), color = Muted, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        Text(if (alarm.snoozed > 0) "${alarm.label}, snoozed" else alarm.label, color = if (alarm.off) Muted else Ink)
                        if (alarm.why.isNotBlank()) Text(alarm.why.replaceFirstChar { it.uppercase() }, color = Muted, fontSize = 14.sp)
                    }
                    Switch(
                        checked = !alarm.off, colors = switchColors(),
                        modifier = Modifier.semantics { contentDescription = "${alarm.label} alarm" },
                        onCheckedChange = { on ->
                            scope.launch {
                                withContext(Dispatchers.IO) { AlarmStore.turn(context, alarm.key, on) }
                                Net.alarm(alarm.key, on)
                                flips++
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun day(at: Long): String {
    val on = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (on) {
        LocalDate.now() -> "today"
        LocalDate.now().plusDays(1) -> "tomorrow"
        else -> on.format(DateTimeFormatter.ofPattern("EEEE"))
    }
}
