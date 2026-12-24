package io.github.garemat.crumpet.ui.components

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.assist.AssistantLostReceiver
import io.github.garemat.crumpet.assist.CrumpetInteractionService
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.assist.ListenService
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.ui.theme.Brass
import io.github.garemat.crumpet.ui.theme.Cream
import io.github.garemat.crumpet.ui.theme.Faint
import io.github.garemat.crumpet.ui.theme.Jade
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.Ok

/** Settings for Crumpet as the phone's assistant. Order matters: Android only allows background
 *  listening for the chosen assistant, so the switch waits for that. */
@Composable
fun AssistantCard() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val always by prefs.alwaysListen.collectAsStateWithLifecycle(false)
    val problem by Ear.problem.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf(CrumpetInteractionService.isAssistant(context)) }
    LifecycleResumeEffect(Unit) {  // coming back from Android's settings
        chosen = CrumpetInteractionService.isAssistant(context)
        onPauseOrDispose { }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ListenService.setEnabled(context, true)
    }
    val micOnly = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    }

    Column {
        Text("Phone assistant", color = Cream, style = MaterialTheme.typography.titleMedium)
        Text(
            if (chosen) "Hold the power button, or swipe up from a corner, to talk to Crumpet over any app."
            else if (AssistantLostReceiver.isLost(context)) AssistantLostReceiver.HOW
            else "Make Crumpet the phone's assistant, so he opens over any app and can see it when you ask.",
            color = if (chosen) Ok else Faint, fontSize = 11.sp,
        )
        if (!chosen) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    if (CrumpetInteractionService.hasMic(context)) {
                        context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    } else micOnly.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Choose Crumpet as assistant", color = Jade) }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Always listen for \"hey crumpet\"", color = Cream, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Works with the app closed and the screen off. Uses battery all day.",
                    color = Faint, fontSize = 11.sp,
                )
            }
            Switch(
                checked = always,
                enabled = chosen || always,
                onCheckedChange = { on ->
                    if (on && !CrumpetInteractionService.hasMic(context)) mic.launch(Manifest.permission.RECORD_AUDIO)
                    else ListenService.setEnabled(context, on)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = Brass),
            )
        }
        problem?.let {
            Spacer(Modifier.height(8.dp))
            Text("Can't hear at the moment: $it", color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Your screen is only sent when you ask about it. Banking and password apps never are.",
            color = Faint, fontSize = 11.sp,
        )
    }
}
