package io.github.garemat.crumpet.push

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.android.appremote.api.error.CouldNotFindSpotifyApp
import com.spotify.android.appremote.api.error.NotLoggedInException
import com.spotify.android.appremote.api.error.UserNotAuthorizedException
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Wakes the Spotify app by briefly binding its App Remote service, so this phone shows up
 *  in the brain's Spotify Connect device list (phone-agency.md "minimal tier"). Connect →
 *  Spotify's process is awake → disconnect immediately; the brain's Web API does ALL actual
 *  control. The wake_spotify action carries zero data, and this object sends none — the only
 *  thing that can happen here is Spotify waking up. Don't grow this into playback control:
 *  that path stays brain-side by design. */
object SpotifyWake {

    // The app's public OAuth identifier (not a secret) — same dashboard app the brain uses.
    // The dashboard must list this package + signing SHA-1 and the redirect URI below.
    private const val CLIENT_ID = "65837cfed82a44328985d8fa79dc2f9b"
    private const val REDIRECT_URI = "crumpet://spotify"

    /** Background wake for the wake_spotify action: never shows auth UI, quick timeout so
     *  the honest ack beats the brain's 8s window. */
    suspend fun wake(context: Context): Boolean = connect(context) == null

    /** One-time setup from the Settings screen: Spotify's own page asking them to approve this app, for a result. App Remote can
     *  ask by itself (showAuthView), but from Spotify's background service, and newer Androids never let that appear. */
    fun approval(activity: Activity): Intent = AuthorizationClient.createLoginActivityIntent(
        activity,
        AuthorizationRequest.Builder(CLIENT_ID, AuthorizationResponse.Type.CODE, REDIRECT_URI).setScopes(arrayOf("app-remote-control")).build(),
    )

    /** What came of [approval]: null if they said yes. The code that comes with a yes isn't used: the yes itself is what counts. */
    fun refusal(resultCode: Int, data: Intent?): String? {
        val said = AuthorizationClient.getResponse(resultCode, data)
        return when (said.type) {
            AuthorizationResponse.Type.CODE, AuthorizationResponse.Type.TOKEN -> null
            AuthorizationResponse.Type.ERROR -> "Spotify said no: ${said.error}"
            else -> "Spotify wasn't approved. Tap to try again."
        }
    }

    /** Returns null on success, else a short message for the UI. */
    suspend fun connect(context: Context, waitMs: Long = 6_000): String? =
        // App Remote wants the main thread; the caller may be on IO (PresenceService).
        withContext(Dispatchers.Main) {
            withTimeoutOrNull(waitMs) {
                suspendCancellableCoroutine { cont ->
                    val params = ConnectionParams.Builder(CLIENT_ID)
                        .setRedirectUri(REDIRECT_URI)
                        .showAuthView(false)
                        .build()
                    SpotifyAppRemote.connect(context, params, object : Connector.ConnectionListener {
                        override fun onConnected(remote: SpotifyAppRemote) {
                            // Connected = the process is awake — that's the whole job.
                            SpotifyAppRemote.disconnect(remote)
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onFailure(error: Throwable) {
                            if (cont.isActive) cont.resume(describe(error))
                        }
                    })
                }
            } ?: "Spotify didn't answer in time"
        }

    private fun describe(e: Throwable): String = when (e) {
        is CouldNotFindSpotifyApp -> "Spotify isn't installed on this phone"
        is NotLoggedInException -> "Open Spotify and log in first"
        is UserNotAuthorizedException ->
            "Spotify hasn't approved Crumpet yet. Tap to try again."
        else -> e.message ?: e.javaClass.simpleName
    }
}
