package io.github.garemat.crumpet

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.garemat.crumpet.alarm.AlarmStore
import io.github.garemat.crumpet.alarm.RingActivity
import io.github.garemat.crumpet.geo.PresenceWorker
import io.github.garemat.crumpet.push.PresenceService
import io.github.garemat.crumpet.sync.SyncWorker
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.InboxViewModel
import io.github.garemat.crumpet.ui.screens.InboxScreen
import io.github.garemat.crumpet.ui.screens.WebAppsScreen
import io.github.garemat.crumpet.ui.screens.CalendarScreen
import io.github.garemat.crumpet.ui.screens.ChatScreen
import io.github.garemat.crumpet.ui.screens.HealthScreen
import io.github.garemat.crumpet.ui.screens.MemoryScreen
import io.github.garemat.crumpet.ui.screens.TodayScreen
import io.github.garemat.crumpet.ui.screens.TranscriptsScreen
import io.github.garemat.crumpet.ui.screens.PlacesScreen
import io.github.garemat.crumpet.ui.screens.SetupScreen
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.OnBright
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import io.github.garemat.crumpet.ui.theme.Ground
import io.github.garemat.crumpet.ui.theme.Surface
import io.github.garemat.crumpet.ui.theme.CrumpetTheme
import io.github.garemat.crumpet.ui.theme.Muted

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, whatever the phone is set to: light icons, or they vanish into it.
        SystemBarStyle.dark(Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        SyncWorker.schedule(applicationContext)
        PresenceWorker.schedule(applicationContext)
        takeRoute(intent)
        setContent { CrumpetTheme { CrumpetApp() } }
    }

    /** Opening the app while an alarm rings always gives a way to stop it. */
    override fun onResume() {
        super.onResume()
        AlarmStore.ringing(this)?.let { startActivity(RingActivity.intent(this, it)) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeRoute(intent)
    }

    private fun takeRoute(intent: android.content.Intent?) {
        intent?.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
    }

    companion object {
        const val EXTRA_ROUTE = "crumpet.route"
        /** A screen a notification asked to open (e.g. the workout); consumed by the nav host. */
        val pendingRoute = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    }
}

private enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    Today("home", "Today", Icons.Outlined.Home),
    Chat("chat", "Chat", Icons.AutoMirrored.Outlined.Chat),
    Inbox("inbox", "Inbox", Icons.Outlined.Inbox),
    Calendar("calendar", "Calendar", Icons.Outlined.CalendarMonth),
}

private val SCREENS = Dest.entries.map { it.route } + listOf("health", "setup", "apps", "places", "transcripts", "memory")

@Composable
private fun CrumpetApp(vm: AppViewModel = viewModel(), inbox: InboxViewModel = viewModel()) {
    val nav = rememberNavController()
    val context = androidx.compose.ui.platform.LocalContext.current

    // Start (and keep) the gateway connection whenever paired config is present — on launch
    // once DataStore loads, and right after Save & connect writes it. Race-free vs the service.
    val pairedUrl by vm.serverUrl.collectAsStateWithLifecycle()
    val pairedToken by vm.token.collectAsStateWithLifecycle()
    LaunchedEffect(pairedUrl, pairedToken) {
        if (pairedUrl.isNotBlank() && pairedToken.isNotBlank()) PresenceService.start(context)
    }

    val route by MainActivity.pendingRoute.collectAsStateWithLifecycle()
    LaunchedEffect(route) {
        // Any app can send this intent, and navigating to a screen that doesn't exist is a crash.
        route?.let { if (it in SCREENS) nav.navigate(it) { popUpTo(nav.graph.findStartDestination().id); launchSingleTop = true }; MainActivity.pendingRoute.value = null }
    }

    val waiting = inbox.state.collectAsStateWithLifecycle().value?.items?.size ?: 0

    // Today is always the bottom of the pile. Restoring it instead would bring back whatever was open on top, like Settings.
    var todayTaps by remember { mutableIntStateOf(0) }
    fun open(d: Dest) {
        if (d == Dest.Today && nav.currentDestination?.route == d.route) todayTaps++
        else if (d == Dest.Today) nav.popBackStack(d.route, inclusive = false)
        else nav.navigate(d.route) {
            popUpTo(nav.graph.findStartDestination().id)
            launchSingleTop = true
        }
    }

    var whole by remember { mutableStateOf(false) }  // an app that wants the room the tabs take
    Scaffold(
        containerColor = Ground,
        bottomBar = {
            if (!whole) NavigationBar(containerColor = Surface) {
                val current by nav.currentBackStackEntryAsState()
                val route = current?.destination
                Dest.entries.forEach { d ->
                    val selected = route?.hierarchy?.any { it.route == d.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { open(d) },
                        icon = {
                            BadgedBox(badge = {
                                if (d == Dest.Inbox && waiting > 0) Badge(containerColor = Lime, contentColor = OnBright) { Text("$waiting") }
                            }) { Icon(d.icon, d.label) }
                        },
                        label = { Text(d.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Ink,
                            selectedTextColor = Ink,
                            indicatorColor = SurfaceHigh,
                            unselectedIconColor = Muted,
                            unselectedTextColor = Muted,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = Dest.Today.route, modifier = Modifier.padding(pad)) {
            composable(Dest.Today.route) {
                TodayScreen(
                    vm, onChat = { open(Dest.Chat) }, onCalendar = { open(Dest.Calendar) },
                    onHealth = { nav.navigate("health") }, onSettings = { nav.navigate("setup") },
                    waiting = waiting, onInbox = { open(Dest.Inbox) }, onTranscripts = { nav.navigate("transcripts") }, onMemory = { nav.navigate("memory") },
                    top = todayTaps,
                )
            }
            composable("health") { HealthScreen(vm) }
            composable(Dest.Calendar.route) { CalendarScreen(vm) }
            composable(Dest.Inbox.route) { InboxScreen(inbox, onReply = { vm.replyTo(it); open(Dest.Chat) }) }
            composable(Dest.Chat.route) { ChatScreen(vm, onCard = { open(Dest.Inbox) }) }
            composable("apps") { WebAppsScreen(vm, onWhole = { whole = it }) }
            composable("transcripts") { TranscriptsScreen() }
            composable("memory") { MemoryScreen() }
            composable("places") { PlacesScreen() }
            composable("setup") {
                SetupScreen(
                    vm = vm,
                    onOpenPlaces = { nav.navigate("places") },
                    onOpenApps = { nav.navigate("apps") },
                    onConnect = { u, t ->
                        vm.savePairing(u, t)  // LaunchedEffect above starts the service once saved
                        android.widget.Toast.makeText(
                            context, "Saved", android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }
}
