package io.github.garemat.crumpet.ui.components

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.sync.PhoneCalendar
import io.github.garemat.crumpet.sync.WorkCalendar
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which calendar on the phone is work's (sync/WorkCalendar). Optional, so Android is only asked once they press Choose. */
@Composable
fun WorkCalendarRow() {
    val context = LocalContext.current
    val activity: Activity? = LocalActivity.current
    val scope = rememberCoroutineScope()
    var about by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Long?>(null) }
    var choices by remember { mutableStateOf<List<PhoneCalendar>?>(null) }
    var looks by remember { mutableIntStateOf(0) }

    suspend fun look() = withContext(Dispatchers.IO) {
        chosen = Prefs(context).workCalendar()
        val id = chosen
        val name = WorkCalendar.calendars(context).firstOrNull { it.id == id }?.name
        about = when {
            id == null -> "So he can plan round your meetings. Only the times leave the phone."
            !WorkCalendar.allowed(context) -> "He's not allowed to see it any more."
            name == null -> "That calendar has gone from this phone. Pick it again."
            else -> runCatching { WorkCalendar.send(context) }.fold(
                { n -> "$name: ${if (n == 1) "1 busy time" else "${n ?: 0} busy times"} in the next two weeks. Only the times leave the phone." },
                { "$name. I couldn't reach him just now, so I'll tell him later." },
            )
        }
    }

    fun offer() = scope.launch { choices = withContext(Dispatchers.IO) { WorkCalendar.calendars(context) } }

    val box = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        when {
            yes -> offer()
            // Android has stopped showing its box, so this is the only way left.
            activity?.shouldShowRequestPermissionRationale(WorkCalendar.PERMISSION) == false ->
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    }

    LifecycleResumeEffect(looks) {
        val job = scope.launch { look() }
        onPauseOrDispose { job.cancel() }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Work calendar", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text(about, color = Muted, fontSize = 14.sp)
        }
        TextButton(onClick = { if (WorkCalendar.allowed(context)) offer() else box.launch(WorkCalendar.PERMISSION) }) {
            Text(if (chosen == null) "Choose" else "Change", color = Green)
        }
    }

    fun pick(id: Long?) {
        choices = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { WorkCalendar.choose(context, id) } }
                .onSuccess { looks++ }
                .onFailure { about = "I couldn't reach him, so nothing has changed. Try again in a bit." }
        }
    }

    choices?.let { list ->
        AlertDialog(
            onDismissRequest = { choices = null },
            containerColor = Surface,
            title = { Text("Which one is work?", color = Ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text("There are no calendars on this phone yet. In Outlook, turn on Sync calendars, then give it a minute.", color = Muted)
                    list.forEach { c ->
                        Column(Modifier.fillMaxWidth().clickable { pick(c.id) }.padding(vertical = 10.dp)) {
                            Text(c.name, color = if (c.id == chosen) Green else Ink)
                            Text(c.account, color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choices = null }) { Text("Close", color = Green) } },
            dismissButton = { if (chosen != null) TextButton(onClick = { pick(null) }) { Text("Stop using it", color = Muted) } },
        )
    }
}
