package io.github.garemat.crumpet

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** A crash used to just close the app, with nothing to go on. Now it leaves its reason on screen. */
class CrumpetApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The crash screen itself: no loops. And alarms ring before the first unlock, when none of this can be read.
        if (processName().let { it.endsWith(":crash") || it.endsWith(":alarm") }) return
        io.github.garemat.crumpet.car.Car.watch(this)
        io.github.garemat.crumpet.audio.Duck.watch(this)
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val shown = runCatching {
                report(this).writeText(describe(this, error))
                startActivity(Intent(this, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }.isSuccess
            // The system's "keeps stopping" box would cover our screen, and its Close would close it.
            if (!shown) system?.uncaughtException(thread, error)
            Process.killProcess(Process.myPid())
        }
    }

    private fun processName(): String =
        if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trim('\u0000', ' ') }.getOrDefault("")

    companion object {
        fun report(context: Context) = File(context.filesDir, "last-crash.txt")

        private fun describe(context: Context, error: Throwable): String {
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull()
            return "Crumpet $version, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n\n" +
                error.stackTraceToString().take(12_000)
        }
    }
}

/** Runs in its own process, in plain views, so that whatever broke the app can't break this too. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val details = runCatching { CrumpetApplication.report(this).readText() }.getOrDefault("No details were saved.")
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad * 3)
        }
        column.addView(TextView(this).apply { text = "Crumpet crashed"; textSize = 24f })
        column.addView(TextView(this).apply {
            text = "Share this so it can be fixed. It stays on your phone unless you do."
            setPadding(0, pad / 2, 0, pad / 2)
        })
        fun button(label: String, onClick: () -> Unit) =
            column.addView(Button(this).apply { text = label; setOnClickListener { onClick() } })
        button("Share details") {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, details), null))
        }
        button("Copy details") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Crumpet crash", details))
        }
        button("Open Crumpet again") {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        column.addView(TextView(this).apply {
            text = details; textSize = 11f; setTextIsSelectable(true); setPadding(0, pad, 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(column) })
    }
}
