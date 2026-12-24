package io.github.garemat.crumpet.assist

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The screenshot Android hands the assistant when it opens. It waits here, in memory, until the
 *  brain says the question was about the screen; otherwise it is dropped when the overlay closes.
 *  A blocked or unidentifiable app means there is no screenshot to give. */
object ScreenShare {
    const val NONE = ""
    const val AVAILABLE = "1"
    const val BLOCKED = "blocked"          // a money, password or health app
    const val UNKNOWN = "unknown"          // Android didn't say which app it is, so it's refused too
    const val NO_PICTURE = "nopicture"     // no screenshot came (the app forbids them, or it failed)
    const val NEEDS_BUTTON = "button"      // Android only shares it when the user opens the assistant
    const val SWITCHED_OFF = "off"         // the user's Android settings withhold the screen

    private const val MAX_EDGE = 1568
    private const val WAIT_MS = 2_000L

    private class Capture {
        val shot = CompletableDeferred<Bitmap?>()
        @Volatile var hasShot = false
        val identified = CompletableDeferred<Boolean>()
        val sources = mutableListOf<List<String>>()
        var count = -1
        var withheld: String? = null
    }

    @Volatile private var current: Capture? = null

    /** [locked]: over the lock screen nothing is ever captured. */
    fun begin(locked: Boolean) {
        current = if (locked) null else Capture()
    }

    fun clear() { current = null }

    fun onScreenshot(bitmap: Bitmap?) {
        val c = current ?: return
        c.hasShot = bitmap != null
        c.shot.complete(bitmap)
    }

    /** Android is set not to share the screen with the assistant, so nothing will arrive. */
    fun onSwitchedOff() { current?.withheld = SWITCHED_OFF }

    /** The wake word opened the overlay and Android won't share the screen for that. */
    fun onNeedsButton() { current?.withheld = NEEDS_BUTTON }

    /** One call per visible app (split screen = several). [sources] = its package and any web
     *  domains shown; an empty list means we can't tell what it is. */
    fun onApp(index: Int, count: Int, sources: List<String>) {
        val c = current ?: return
        c.count = count
        c.sources += sources
        if (sources.any(ScreenPolicy::isBlocked)) c.identified.complete(false)
        else if (c.sources.size >= count.coerceAtLeast(1)) c.identified.complete(true)
    }

    /** What to tell the brain with a voice turn. */
    suspend fun status(): String {
        val c = current ?: return NONE
        c.withheld?.let { return it }
        withTimeoutOrNull(WAIT_MS) { c.identified.await(); c.shot.await() }
        return when {
            c.sources.any { it.any(ScreenPolicy::isBlocked) } -> BLOCKED
            !c.identified.isCompleted || c.sources.any { it.isEmpty() } -> UNKNOWN
            !c.shot.isCompleted || c.shot.await() == null -> NO_PICTURE
            else -> AVAILABLE
        }
    }

    /** What Android delivered, for the brain's log when a screenshot is refused. */
    fun detail(): String = current?.let { c ->
        val shot = if (!c.shot.isCompleted) "late" else if (c.hasShot) "yes" else "empty"
        "picture=$shot apps=${c.sources.size}/${c.count} ${c.sources.map { it.take(3) }}"
    } ?: "no session"

    suspend fun jpeg(): ByteArray? {
        val c = current ?: return null
        if (status() != AVAILABLE) return null
        val shot = c.shot.await() ?: return null
        return withContext(Dispatchers.Default) {
            // The system may hand over a GPU-backed bitmap, which can't be scaled or read directly.
            val soft = shot.copy(Bitmap.Config.ARGB_8888, false)
            val scale = (MAX_EDGE.toFloat() / maxOf(soft.width, soft.height)).coerceAtMost(1f)
            val small = Bitmap.createScaledBitmap(
                soft, (soft.width * scale).toInt(), (soft.height * scale).toInt(), true,
            )
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }
    }
}

/** Apps and sites whose screens never leave the phone. Matching is by name, so it can miss one;
 *  most banking and password apps also refuse screenshots themselves. */
object ScreenPolicy {
    private val PARTS = listOf(
        "bank", "monzo", "starling", "revolut", "barclay", "hsbc", "lloyds", "natwest", "santander",
        "nationwide", "halifax", "tsb", "firstdirect", "rbs", "chase", "amex", "americanexpress",
        "paypal", "klarna", "wise", "transferwise", "coinbase", "kraken", "binance", "trading212",
        "vanguard", "hargreaves", "wallet", "walletnfcrel", "bitwarden", "vaultwarden", "onepassword", "1password",
        "agilebits", "lastpass", "dashlane", "keepass", "keepassdroid", "protonpass", "authenticator",
        "authy", "aegis", "nhs", "nhsapp",
        // Apps whose package doesn't carry their name: Monzo, Lloyds/Halifax/Bank of Scotland, Curve, 2FAS, Keeper, Cash App
        "getmondo", "grppl", "imaginecurve", "twofasapp", "callpod", "squareup",
        "virginmoney", "nutmeg", "enpass", "nordpass",
    )
    private val CONTAINS = PARTS.filter { it.length >= 6 || it == "bank" || it == "monzo" || it == "aegis" }

    fun isBlocked(source: String): Boolean {
        val s = source.lowercase()
        if (s.startsWith("proton.android.pass") || s == "pass.proton.me" || s.startsWith("io.ente.auth")) return true
        return s.split('.', '_', '-').any { it in PARTS } || CONTAINS.any { it in s }
    }
}
