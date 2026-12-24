package io.github.garemat.crumpet.ui.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material3.SwitchDefaults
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
import io.github.garemat.crumpet.notify.NotificationReader
import io.github.garemat.crumpet.ui.theme.Brass
import io.github.garemat.crumpet.ui.theme.Cream
import io.github.garemat.crumpet.ui.theme.Faint
import io.github.garemat.crumpet.ui.theme.Jade
import io.github.garemat.crumpet.ui.theme.Ok
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings for "what have I missed?": Android's access switch, then which apps he may read. */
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
    val chosen by prefs.notificationApps.collectAsStateWithLifecycle(emptySet())
    val whileLocked by prefs.notificationsWhileLocked.collectAsStateWithLifecycle(false)
    var picking by remember { mutableStateOf(false) }

    Column {
        Text("What have I missed?", color = Cream, style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                !access -> "Ask Crumpet what you've missed and he reads your waiting notifications, from the apps you pick."
                chosen.isEmpty() -> "Now pick the apps he can read."
                else -> "He can read ${chosen.size} app${if (chosen.size == 1) "" else "s"}, only when you ask."
            },
            color = if (access && chosen.isNotEmpty()) Ok else Faint, fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (!access) {
            OutlinedButton(
                onClick = {
                    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        NotificationReader.component(context).flattenToString(),
                    )
                    try {
                        context.startActivity(detail)
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Allow notification access", color = Jade) }
            Spacer(Modifier.height(6.dp))
            Text(
                "Greyed out? Open App info below, tap ⋮ at the top, then \"Allow restricted settings\".",
                color = Faint, fontSize = 11.sp,
            )
            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("App info", color = Jade) }
        } else {
            OutlinedButton(onClick = { picking = !picking }, modifier = Modifier.fillMaxWidth()) {
                Text(if (picking) "Done" else "Choose apps", color = Jade)
            }
            if (picking) {
                val apps by produceState(emptyList<Pair<String, String>>()) {
                    value = withContext(Dispatchers.IO) { NotificationReader.choices(context) }
                }
                for ((pkg, label) in apps) {
                    val on = pkg in chosen
                    val toggle = { scope.launch { prefs.setNotificationApp(pkg, !on) }; Unit }
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = toggle),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = { toggle() }, colors = CheckboxDefaults.colors(checkedColor = Brass))
                        Text(label, color = Cream, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Even when the phone is locked", color = Cream, fontSize = 14.sp)
                    Text("Anyone in earshot could ask.", color = Faint, fontSize = 11.sp)
                }
                Switch(
                    checked = whileLocked,
                    onCheckedChange = { on -> scope.launch { prefs.setNotificationsWhileLocked(on) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = Brass),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Read on your own PC, never by Claude. Banking and password apps can't be picked, and login codes are left out.",
            color = Faint, fontSize = 11.sp,
        )
    }
}
