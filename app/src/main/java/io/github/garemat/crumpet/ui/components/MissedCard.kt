package io.github.garemat.crumpet.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.notify.MessageStore
import io.github.garemat.crumpet.notify.NotificationReader
import io.github.garemat.crumpet.ui.screens.switchColors
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings for "what have I missed?": which apps to leave out, and clearing what's kept. */
@Composable
fun MissedCard() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(NotificationReader.hasAccess(context)) }
    LifecycleResumeEffect(Unit) {
        access = NotificationReader.hasAccess(context)
        onPauseOrDispose { }
    }
    val out by prefs.notificationsLeftOut.collectAsStateWithLifecycle(emptySet())
    val whileLocked by prefs.notificationsWhileLocked.collectAsStateWithLifecycle(false)
    var picking by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }

    Column {
        Text("What have I missed?", color = Ink, style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                !access -> "Needs the notification access step above first."
                out.isEmpty() -> "He can read every app's notifications."
                else -> "He can read every app's notifications, except ${out.size} you've left out."
            },
            color = if (access) Green else Muted, fontSize = 14.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (access) {
            OutlinedButton(onClick = { picking = !picking }, modifier = Modifier.fillMaxWidth()) {
                Text(if (picking) "Done" else "Leave apps out", color = Green)
            }
            if (picking) {
                val apps by produceState(emptyList<Pair<String, String>>()) {
                    value = withContext(Dispatchers.IO) { NotificationReader.choices(context) }
                }
                Text("Tick the ones he should never read.", color = Muted, fontSize = 14.sp)
                for ((pkg, label) in apps) {
                    val on = pkg in out
                    val toggle = {
                        scope.launch {
                            prefs.setNotificationsLeftOut(pkg, !on)
                            if (!on) withContext(Dispatchers.IO) { MessageStore.of(context).forgetApp(pkg) }
                        }
                        Unit
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = toggle),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = { toggle() }, colors = CheckboxDefaults.colors(checkedColor = Green))
                        Text(label, color = Ink, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Even when the phone is locked", color = Ink, fontSize = 14.sp)
                    Text("Anyone in earshot could ask.", color = Muted, fontSize = 14.sp)
                }
                Switch(
                    checked = whileLocked,
                    onCheckedChange = { on -> scope.launch { prefs.setNotificationsWhileLocked(on) } },
                    colors = switchColors(),
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { scope.launch { withContext(Dispatchers.IO) { MessageStore.of(context).forgetAll() }; cleared = true } },
                enabled = !cleared, modifier = Modifier.fillMaxWidth(),
            ) { Text(if (cleared) "Deleted" else "Delete the messages he's kept", color = if (cleared) Muted else Green) }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Messages are kept on this phone for two days, then deleted. Your own PC reads them to answer you and to spot plans, " +
                "never Claude. Password apps and login codes are always left out.",
            color = Muted, fontSize = 14.sp,
        )
    }
}
