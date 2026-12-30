package io.github.garemat.crumpet.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.components.AssistantCard
import io.github.garemat.crumpet.ui.components.MissedCard
import io.github.garemat.crumpet.ui.components.SetupCard
import io.github.garemat.crumpet.ui.components.UpdateRow
import io.github.garemat.crumpet.ui.components.WorkCalendarRow
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.OnBright

@Composable
fun SetupScreen(vm: AppViewModel, onOpenPlaces: () -> Unit, onOpenApps: () -> Unit, onConnect: (String, String) -> Unit) {
    val syncMsg by vm.syncMsg.collectAsStateWithLifecycle()
    val spotifyMsg by vm.spotifyMsg.collectAsStateWithLifecycle()
    val spotify by vm.spotify.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val renewSpotify: () -> Unit = { vm.openSpotify { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }
    val connected by vm.connected.collectAsStateWithLifecycle()
    LifecycleResumeEffect(connected) {
        vm.lookAtSpotify()
        onPauseOrDispose { }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text("Settings", style = MaterialTheme.typography.displaySmall, color = Ink)
        Spacer(Modifier.height(16.dp))
        Connection(vm, onConnect)
        Spacer(Modifier.height(28.dp))

        SetupCard(vm.health, spotifyMsg, onSpotify = renewSpotify, onHealthAllowed = { vm.syncNow() })

        SectionTitle("Talking to him")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            AssistantCard()
            Spacer(Modifier.height(20.dp))
            MissedCard()
        }

        Spacer(Modifier.height(28.dp))
        SectionTitle("What he knows")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            Line("Places", "Home, work, the gym. Only the names leave the phone.", "Manage places", onOpenPlaces)
            PresenceStatus()
            Spacer(Modifier.height(16.dp))
            WorkCalendarRow()
            Spacer(Modifier.height(16.dp))
            Line("Health", syncMsg ?: "Sent every 3 hours, and when you open the app.", "Sync now") { vm.syncNow() }
        }

        Spacer(Modifier.height(28.dp))
        SectionTitle("The app")
        Spacer(Modifier.height(10.dp))
        SoftCard {
            UpdateRow(vm)
            Spacer(Modifier.height(16.dp))
            if (spotify.page.isNotBlank()) {
                Line("Spotify", spotifyMsg ?: spotify.about, "Renew", renewSpotify)
                Spacer(Modifier.height(16.dp))
            }
            Line("His web apps", "The little ones he's built for you.", "Open his apps", onOpenApps)
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** The address and token: open until they've been filled in, then tucked away behind the status. */
@Composable
private fun Connection(vm: AppViewModel, onConnect: (String, String) -> Unit) {
    val savedUrl by vm.serverUrl.collectAsStateWithLifecycle()
    val savedToken by vm.token.collectAsStateWithLifecycle()
    val connected by vm.connected.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var url by remember(savedUrl) { mutableStateOf(savedUrl) }
    var token by remember(savedToken) { mutableStateOf(savedToken) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val paired = savedUrl.isNotBlank() && savedToken.isNotBlank()

    SoftCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(if (connected) Green else Muted))
            Spacer(Modifier.width(10.dp))
            Text(status, color = if (connected) Green else Muted, modifier = Modifier.weight(1f))
            if (paired) TextButton(onClick = { editing = !editing }) { Text(if (editing) "Close" else "Change", color = Green) }
        }
        if (editing || !paired) {
            Spacer(Modifier.height(14.dp))
            Field("Crumpet's address, like http://10.99.0.1:8810", url) { url = it }
            Spacer(Modifier.height(10.dp))
            Field("Device token", token, password = true) { token = it }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onConnect(url.trim(), token.trim()); editing = false },
                enabled = url.isNotBlank() && token.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = OnBright),
            ) { Text("Save & connect") }
        }
    }
}

@Composable
private fun Line(title: String, about: String, button: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, style = MaterialTheme.typography.titleMedium)
            Text(about, color = Muted, fontSize = 14.sp)
        }
        TextButton(onClick = onClick) { Text(button, color = Green) }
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
