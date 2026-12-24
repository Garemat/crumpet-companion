package io.github.garemat.crumpet.geo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One-shot platform location fix (no Play services — LocationManager only). Shared by the
 *  presence worker and the Places screen's "use current location". Null when no provider is
 *  enabled, permission is missing, or nothing fixes in time. */
@SuppressLint("MissingPermission") // callers check; a refusal is caught
object Locator {

    /** Asks each provider in turn: on a phone without Google the first one can be switched on yet
     *  answer with nothing, straight away, while GPS would have worked. */
    suspend fun currentFix(context: Context, timeoutMs: Long = 60_000): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }

        return withTimeoutOrNull(timeoutMs) {
            providers.forEachIndexed { i, provider ->
                // Share the time out, so a silent provider can't use it all up.
                val fix = withTimeoutOrNull(timeoutMs / (providers.size - i + 1)) { ask(context, lm, provider) }
                if (fix != null) return@withTimeoutOrNull fix
            }
            // Nothing live: a fix some app got in the last few minutes is as good.
            providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.elapsedRealtimeNanos }
                ?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < RECENT_NS }
        }
    }

    private suspend fun ask(context: Context, lm: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    lm, provider, signal, ContextCompat.getMainExecutor(context),
                ) { location -> if (cont.isActive) cont.resume(location) }
            } catch (_: SecurityException) {
                if (cont.isActive) cont.resume(null)
            }
        }

    private const val RECENT_NS = 5 * 60 * 1_000_000_000L
}
