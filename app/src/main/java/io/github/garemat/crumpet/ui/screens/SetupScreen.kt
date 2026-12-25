package io.github.garemat.crumpet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.components.AssistantCard
import io.github.garemat.crumpet.ui.components.MissedCard
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(
    vm: AppViewModel,
    onOpenPlaces: () -> Unit,
    onOpenApps: () -> Unit,
    onRequestHealth: () -> Unit,
    onRequestOther: () -> Unit,
    onConnect: (String, String) -> Unit,
) {
    val savedUrl by vm.serverUrl.collectAsStateWithLifecycle()
    val savedToken by vm.token.collectAsStateWithLifecycle()
    val connected by vm.connected.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val syncMsg by vm.syncMsg.collectAsStateWithLifecycle()
    val spotifyMsg by vm.spotifyMsg.collectAsStateWithLifecycle()

    var url by remember(savedUrl) { mutableStateOf(savedUrl) }
    var token by remember(savedToken) { mutableStateOf(savedToken) }

    var healthOk by remember { mutableStateOf(false) }
    var notifyOk by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {  // also runs when a permission box closes
        notifyOk = NotificationManagerCompat.from(context).areNotificationsEnabled()
        scope.launch { healthOk = runCatching { vm.health.hasAllPermissions() }.getOrDefault(false) }
        onPauseOrDispose { }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.displaySmall, color = Ink)

        Spacer(Modifier.height(16.dp))
        SectionTitle("Connect to Crumpet")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(11.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (connected) Green else Muted),
                )
                Spacer(Modifier.width(10.dp))
                Text(status, color = if (connected) Green else Muted)
            }
            Spacer(Modifier.height(14.dp))
            Field("Brain address (e.g. http://10.99.0.1:8810)", url) { url = it }
            Spacer(Modifier.height(10.dp))
            Field("Device token", token, password = true) { token = it }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onConnect(url.trim(), token.trim()) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
            ) { Text("Save & connect") }
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("Talk to Crumpet")
        Spacer(Modifier.height(10.dp))
        SoftCard { AssistantCard() }
        Spacer(Modifier.height(12.dp))
        SoftCard { MissedCard() }

        Spacer(Modifier.height(22.dp))
        SectionTitle("Permissions")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Text("Health Connect", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text("Nutrition · weight · activity · sleep (read-only)", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            if (healthOk) Text("On", color = Green, fontSize = 13.sp)
            else OutlinedButton(onClick = onRequestHealth, modifier = Modifier.fillMaxWidth()) {
                Text("Grant Health Connect", color = Green)
            }
            Spacer(Modifier.height(12.dp))
            Text("Notifications", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text("Receive Crumpet's nudges", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            if (notifyOk) Text("On", color = Green, fontSize = 13.sp)
            else OutlinedButton(onClick = onRequestOther, modifier = Modifier.fillMaxWidth()) {
                Text("Grant notifications", color = Green)
            }
            Spacer(Modifier.height(12.dp))
            Text("Spotify", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text(
                "Lets Crumpet wake Spotify here so this phone shows up as a playback device",
                color = Muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { vm.connectSpotify() }, modifier = Modifier.fillMaxWidth()) {
                Text("Connect Spotify (one-time)", color = Green)
            }
            spotifyMsg?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = if (it.startsWith("Connected")) Green else Muted, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("Presence")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Text("Places & presence", color = Ink, style = MaterialTheme.typography.titleMedium)
            Text(
                "Geofence your own places (Home/Office/Gym) so Crumpet knows where you are — " +
                    "labels only, coordinates never leave the phone. At a place called Gym he's your trainer.",
                color = Muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(8.dp))
            PresenceStatus()
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenPlaces, modifier = Modifier.fillMaxWidth()) {
                Text("Manage places", color = Green)
            }
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("Sync")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Text("Health data syncs every 3 hours, on open, and when you tap below.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { vm.syncNow() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
            ) { Text("Sync now") }
            syncMsg?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = if (it.startsWith("Synced")) Green else Muted, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("His web apps")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Text("The little apps Crumpet has built for you.", color = Muted)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenApps, modifier = Modifier.fillMaxWidth()) { Text("Open his apps", color = Green) }
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("App updates")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Text(
                "You're on v${vm.currentVersion}." +
                    (update?.let { "  Update to v${it.version} is available — see Today." } ?: "  Up to date."),
                color = Muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { vm.checkForUpdate() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Check for updates", color = Green) }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Field(label: String, value: String, password: Boolean = false, onChange: (String) -> Unit) {
    TextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = SurfaceHigh,
            unfocusedContainerColor = SurfaceHigh,
            focusedTextColor = Ink,
            unfocusedTextColor = Ink,
            focusedLabelColor = Green,
            unfocusedLabelColor = Muted,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = Green,
        ),
    )
}
