package io.github.garemat.crumpet.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.theme.Coral
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted

/** Which version this is, and one button that does the whole update: look, download, open the installer. */
@Composable
fun UpdateRow(vm: AppViewModel) {
    val context = LocalContext.current
    val update by vm.update.collectAsStateWithLifecycle()
    val progress by vm.downloadProgress.collectAsStateWithLifecycle()
    val error by vm.updateError.collectAsStateWithLifecycle()
    val message by vm.updateMsg.collectAsStateWithLifecycle()

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                update?.let { "Version ${it.version} is ready" } ?: "Version ${vm.currentVersion}",
                color = Ink, style = MaterialTheme.typography.titleMedium,
            )
            val under = progress?.let { "Downloading, ${(it * 100).toInt()}%" } ?: message ?: update?.let { "You have ${vm.currentVersion}" }
            under?.let { Text(it, color = Muted, fontSize = 14.sp) }
        }
        if (progress == null) {
            TextButton(onClick = { if (update != null) vm.downloadAndInstall(context) else vm.updateNow(context) }) {
                Text(if (update != null) "Update" else "Check for updates", color = Green)
            }
        }
    }
    progress?.let {
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = Green)
    }
    error?.let { Text(it, color = Coral, fontSize = 14.sp) }
}
