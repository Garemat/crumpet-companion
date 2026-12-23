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
    const val BLOCKED = "blocked"

    private const val MAX_EDGE = 1568
    private const val WAIT_MS = 2_000L

    private class Capture {
        val shot = CompletableDeferred<Bitmap?>()
        val blocked = CompletableDeferred<Boolean>()
        val sources = mutableListOf<String?>()
    }

    @Volatile private var current: Capture? = null

    /** [locked]: over the lock screen nothing is ever captured. */
    fun begin(locked: Boolean) {
        current = if (locked) null else Capture()
    }

    fun clear() { current = null }

    fun onScreenshot(bitmap: Bitmap?) { current?.shot?.complete(bitmap) }

    /** One call per visible app (split screen = several). [sources] = its package and any web
     *  domains shown; an empty list means we can't tell what it is, which counts as blocked. */
    fun onApp(index: Int, count: Int, sources: List<String>) {
        val c = current ?: return
        if (sources.isEmpty() || sources.any(ScreenPolicy::isBlocked)) c.blocked.complete(true)
        c.sources += sources.firstOrNull()
        if (c.sources.size >= count.coerceAtLeast(1)) c.blocked.complete(false)
    }

    /** What to tell the brain with a voice turn. */
    suspend fun status(): String {
        val c = current ?: return NONE
        val ok = withTimeoutOrNull(WAIT_MS) { !c.blocked.await() && c.shot.await() != null } ?: false
        return if (ok) AVAILABLE else BLOCKED
    }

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
    )
    private val CONTAINS = PARTS.filter { it.length >= 6 || it == "bank" || it == "monzo" || it == "aegis" }

    fun isBlocked(source: String): Boolean {
        val s = source.lowercase()
        if (s.startsWith("proton.android.pass") || s == "pass.proton.me") return true
        return s.split('.', '_', '-').any { it in PARTS } || CONTAINS.any { it in s }
    }
}
