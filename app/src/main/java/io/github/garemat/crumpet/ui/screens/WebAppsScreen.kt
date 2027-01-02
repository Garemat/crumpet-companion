package io.github.garemat.crumpet.ui.screens

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.ui.AppViewModel
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import org.json.JSONObject

/** Crumpet's self-built web apps, inside the companion: a WebView on the brain's app
 *  launcher (`https://crumpet/app/` — the Caddy TLS edge; the hostname is WireGuard-pushed
 *  DNS and the internal-CA root is a user cert, trusted via networkSecurityConfig). The
 *  stored gateway token is injected into the origin's localStorage under `crumpet-token` —
 *  the key every served app reads (the review gate seeds it the same way) — at page start
 *  AND finish, so apps open already authenticated and the user never sees a token prompt.
 *  New apps Crumpet publishes appear in the launcher list with zero companion changes. */

private const val APPS_HOST = "crumpet"
private const val APPS_URL = "https://$APPS_HOST/app/"
private const val TOKEN_KEY = "crumpet-token"

internal enum class Table { No, Yes, Life }

internal fun tableAt(url: String?): Table {
    val (page, view) = (url ?: "").substringBefore('#') to (url ?: "").substringAfter('#', "")
    return when {
        !page.startsWith("${APPS_URL}magic/") -> Table.No
        view == "life" -> Table.Life
        else -> Table.Yes
    }
}

private fun inject(view: WebView, token: String) {
    // Only Crumpet's own pages: an app that links elsewhere mustn't take the token with it.
    val at = Uri.parse(view.url ?: return)
    if (token.isBlank() || at.scheme != "https" || at.host != APPS_HOST) return
    // JSONObject.quote → a safe JS string literal, whatever the token contains.
    val js = "try{localStorage.setItem('$TOKEN_KEY',${JSONObject.quote(token)})}catch(e){}"
    view.evaluateJavascript(js, null)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebAppsScreen(vm: AppViewModel, onWhole: (Boolean) -> Unit = {}) {
    val token by vm.token.collectAsStateWithLifecycle()
    val latestToken = rememberUpdatedState(token)
    var web by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    // The Magic table's life view lies in the middle of the table for hours: all of the screen, always on, and it mustn't turn round
    // when somebody knocks it. The brain's page can't ask for that itself, so it's read from its address.
    var table by remember { mutableStateOf(Table.No) }
    val activity = LocalActivity.current
    val whole by rememberUpdatedState(onWhole)
    DisposableEffect(table, activity) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (table == Table.Life) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        whole(table != Table.No)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            bars?.show(WindowInsetsCompat.Type.systemBars())
            whole(false)
        }
    }

    // System back walks the WebView history first (launcher → app → back to launcher).
    BackHandler(enabled = canGoBack) { web?.goBack() }

    if (failed) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center) {
            Text("Can't reach Crumpet's apps", style = MaterialTheme.typography.titleLarge, color = Ink)
            Spacer(Modifier.height(8.dp))
            Text("They need WireGuard on and your PC awake.", color = Muted)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { failed = false }) { Text("Try again") }
        }
        return
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true   // the apps ARE JS
                settings.domStorageEnabled = true   // token + the apps' offline caches
                webViewClient = object : WebViewClient() {
                    // Start usually beats the app's scripts; finish guarantees the key is
                    // there before any user-triggered fetch reads it. Idempotent either way.
                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        inject(view, latestToken.value)
                    }

                    // Also called when only the part after the # changes, as the Magic table's pages do.
                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        table = tableAt(url)
                        canGoBack = view.canGoBack()
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (!request.isForMainFrame) return
                        failed = true  // otherwise it's a blank screen
                        table = Table.No
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        inject(view, latestToken.value)
                        canGoBack = view.canGoBack()
                    }
                }
                web = this
                loadUrl(APPS_URL)
            }
        },
        update = { view ->
            // DataStore can deliver the token after first composition — re-inject then.
            if (token.isNotBlank()) inject(view, token)
        },
    )
}
