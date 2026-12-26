package io.github.garemat.crumpet.ui.components

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.garemat.crumpet.assist.AssistantLostReceiver
import io.github.garemat.crumpet.assist.CrumpetInteractionService
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.geo.PresenceWorker
import io.github.garemat.crumpet.health.HealthRepo
import io.github.garemat.crumpet.notify.NotificationReader
import io.github.garemat.crumpet.push.Texts
import io.github.garemat.crumpet.ui.screens.SectionTitle
import io.github.garemat.crumpet.ui.screens.SoftCard
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright
import kotlinx.coroutines.launch

/** Something Android has to allow, in the order they're asked for. */
private enum class Need(val label: String, val why: String) {
    Notify("Notifications", "So his messages reach you."),
    Alarms("Alarms over the lock screen", "So an alarm fills the screen when it rings."),
    Mic("Microphone", "So he can hear you."),
    Location("Location", "To know when you're home or at the gym. Only the name of the place leaves the phone."),
    LocationAlways("Location all the time", "Pick \"Allow all the time\", so that works with the app closed."),
    Health("Health Connect", "Your food, weight, steps, sleep and workouts. He only reads them."),
    Assistant("Phone assistant", "Choose Crumpet, so he opens over any app."),
    Missed("Notification access", "For \"what have I missed?\". Greyed out? In App info, tap the three dots, then \"Allow restricted settings\"."),
    Texts("Texts", "So he can find someone in your contacts, and send a text once you've said yes to it. Greyed out? In App info, tap the three dots, then \"Allow restricted settings\"."),
    Install("Installing updates", "So he can update himself."),
    Spotify("Spotify", "So he can start music on this phone."),
}

private suspend fun missing(context: Context, health: HealthRepo): List<Need> = Need.entries.filterNot { need ->
    when (need) {
        Need.Notify -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        Need.Alarms -> Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        Need.Mic -> CrumpetInteractionService.hasMic(context)
        Need.Location -> PresenceWorker.hasLocationPermission(context)
        Need.LocationAlways -> PresenceWorker.hasBackgroundPermission(context)
        Need.Health -> !health.available || runCatching { health.hasAllPermissions() }.getOrDefault(false)
        Need.Assistant -> CrumpetInteractionService.isAssistant(context)
        Need.Missed -> NotificationReader.hasAccess(context)
        Need.Texts -> !Texts.possible(context) || Texts.allowed(context)
        Need.Install -> context.packageManager.canRequestPackageInstalls()
        Need.Spotify -> !hasSpotify(context) || Prefs(context).spotifyConnected()
    }
}

private fun hasSpotify(context: Context) = try {
    context.packageManager.getPackageInfo("com.spotify.music", 0)
    true
} catch (_: PackageManager.NameNotFoundException) {
    false
}

/** Everything Android still has to allow, as one run-through. Not there at all once nothing's missing. */
@Composable
fun SetupCard(health: HealthRepo, spotifyMsg: String?, onSpotify: () -> Unit, onHealthAllowed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var left by remember { mutableStateOf(emptyList<Need>()) }
    var running by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(emptyList<String>()) }  // once each per run: a "no" doesn't loop

    // Nothing to do with the answers here: coming back to the app is what moves things on, for boxes and settings alike.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val healthBox = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { onHealthAllowed() }

    fun open(action: String, own: Boolean = false) {
        val intent = Intent(action)
        if (own) intent.data = Uri.parse("package:${context.packageName}")
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** [again]: tapped by itself after an earlier no. Android stops showing a box that's been refused, so go to App info. */
    fun ask(need: Need, again: Boolean) {
        val boxes = when (need) {
            Need.Notify -> if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else null
            Need.Mic -> arrayOf(Manifest.permission.RECORD_AUDIO)
            Need.Location -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            Need.Texts -> Texts.PERMISSIONS
            Need.LocationAlways -> arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else -> null
        }
        when {
            boxes != null && !again -> permissions.launch(boxes)
            need == Need.Health -> healthBox.launch(health.permissions)
            need == Need.Assistant -> open(Settings.ACTION_VOICE_INPUT_SETTINGS)
            need == Need.Missed -> if (again) open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own = true) else try {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        NotificationReader.component(context).flattenToString(),
                    ),
                )
            } catch (_: ActivityNotFoundException) {
                open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            need == Need.Alarms && Build.VERSION.SDK_INT >= 34 -> open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own = true)
            need == Need.Install -> open(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, own = true)
            need == Need.Spotify -> onSpotify()
            else -> open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own = true)
        }
        asked = asked + need.name
    }

    fun next() {
        // Without plain location, asking for it all the time does nothing.
        val need = left.firstOrNull { it.name !in asked && !(it == Need.LocationAlways && Need.Location in left) }
        if (need == null) running = false else ask(need, again = false)
    }

    LifecycleResumeEffect(Unit) {
        val job = scope.launch {
            left = missing(context, health)
            if (running) next()
        }
        onPauseOrDispose { job.cancel() }
    }

    if (left.isEmpty()) return
    SectionTitle("Finish setting up")
    Spacer(Modifier.height(10.dp))
    SoftCard {
        left.forEach { need ->
            Column(
                Modifier.fillMaxWidth().clickable { ask(need, again = need.name in asked) }.padding(vertical = 6.dp),
            ) {
                Text(need.label, color = Ink, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (need == Need.Assistant && AssistantLostReceiver.isLost(context)) AssistantLostReceiver.HOW else need.why,
                    color = Muted, fontSize = 14.sp,
                )
                if (need == Need.Spotify && spotifyMsg != null) Text(spotifyMsg, color = Green, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { asked = emptyList(); running = true; next() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
        ) { Text(if (left.size == 1) "Allow it" else "Go through these ${left.size}") }
    }
    Spacer(Modifier.height(28.dp))
}
