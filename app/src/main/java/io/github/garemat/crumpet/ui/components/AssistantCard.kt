package io.github.garemat.crumpet.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import io.github.garemat.crumpet.assist.CrumpetInteractionService
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.assist.ListenService
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.ui.screens.switchColors
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted

/** The always-listening switch. Android only allows it for the chosen assistant (SetupCard sees to that). */
@Composable
fun AssistantCard() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val always by prefs.alwaysListen.collectAsStateWithLifecycle(false)
    val problem by Ear.problem.collectAsStateWithLifecycle()
    var ready by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        ready = CrumpetInteractionService.isAssistant(context) && CrumpetInteractionService.hasMic(context)
        onPauseOrDispose { }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Always listen for \"hey crumpet\"", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    !ready && !always -> "Needs the microphone and phone assistant steps above first."
                    problem != null -> "Can't hear at the moment: $problem"
                    else -> "Works with the app closed and the screen off. Uses battery all day."
                },
                color = Muted, fontSize = 14.sp,
            )
        }
        Switch(
            checked = always,
            enabled = ready || always,
            onCheckedChange = { ListenService.setEnabled(context, it) },
            colors = switchColors(),
        )
    }
}
