package io.github.garemat.crumpet.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.lifecycle.lifecycleScope
import io.github.garemat.crumpet.data.Prefs
import kotlinx.coroutines.launch

/** One of his apps, running on a phone on the PC (brain: core/tryout.py): a page of the brain's that shows its screen and passes touches on. */
class LiveActivity : ComponentActivity() {

    companion object {
        private const val PATH = "path"
        private val OURS = Regex("/live/[A-Za-z0-9_-]{16,}")

        /** Only a live view, and only from the brain itself. */
        fun isLive(path: String) = OURS.matches(path)

        fun open(context: Context, path: String) {
            if (isLive(path)) context.startActivity(Intent(context, LiveActivity::class.java).putExtra(PATH, path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(PATH).orEmpty()
        if (!isLive(path)) return finish()
        val view = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true  // it's one page
            }
        }
        web = view
        setContentView(android.widget.FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            fitsSystemWindows = true
            addView(view)
        })
        // Back goes to the phone being looked at. Leaving is the page's own button, or swiping away.
        onBackPressedDispatcher.addCallback(this) { view.evaluateJavascript("window.phoneBack ? phoneBack() : null") { if (it != "true") finish() } }
        view.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun close() = runOnUiThread { finish() }
        }, "app")
        lifecycleScope.launch {
            val (base, _, _) = Prefs(this@LiveActivity).config()
            if (base.isBlank()) finish() else view.loadUrl(base.trimEnd('/') + path)
        }
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }
}
