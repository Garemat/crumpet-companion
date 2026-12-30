package io.github.garemat.crumpet.car

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.service.media.MediaBrowserService
import android.util.Log
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.assist.CrumpetInteractionService
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.net.Net
import io.github.garemat.crumpet.notify.NotificationReader
import io.github.garemat.crumpet.ui.Tap
import io.github.garemat.crumpet.ui.onTap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Him on the car's screen, beside the map. To Android Auto he's a music app: his face is the cover, what's written under it is what's playing in
 *  whichever app really plays it, and the buttons are passed on to that app. One more button talks to him. Nothing that was said is ever written here. */
class CarMedia : MediaBrowserService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession
    private val players by lazy { getSystemService(MediaSessionManager::class.java) }
    private val reader by lazy { ComponentName(this, NotificationReader::class.java) }
    private var player: MediaController? = null
    private var look = Look.Resting
    private var pressed: Job? = null  // they pressed play here, and the app it was passed on to hasn't begun
    private var masked = false
    private var maskEnds: Job? = null
    private val covers = mutableMapOf<Int, Bitmap>()

    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val playing = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.state == PlaybackState.STATE_PLAYING) pressed?.cancel()
            follow()  // another app may have taken over
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) = show()
        override fun onSessionDestroyed() = follow()
    }

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Crumpet").apply {
            setCallback(buttons)
            isActive = true
        }
        sessionToken = session.sessionToken
        // Needs the notification access he has for "what have I missed". Without it he's there, but can't see what's playing.
        runCatching { players.addOnActiveSessionsChangedListener(changed, reader) }.onFailure { Log.w(TAG, "can't see what's playing", it) }
        follow()
        scope.launch {
            combine(Ear.listening, VoiceSession.state) { hearing, state -> lookOf(hearing, state) }.distinctUntilChanged().collect { look = it; show() }
        }
        scope.launch {
            Net.frames.collect { frame -> if (frame.type == "private") mask(frame.seconds ?: 0) }
        }
        Net.engaged(true)
    }

    override fun onDestroy() {
        Net.engaged(false)
        players.removeOnActiveSessionsChangedListener(changed)
        player?.unregisterCallback(playing)
        session.release()
        scope.cancel()
        super.onDestroy()
    }

    /** Android Auto and this app. Android has checked that the name goes with the caller. */
    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot? =
        if (client == ANDROID_AUTO || uid == Process.myUid()) BrowserRoot(ROOT, null) else null

    override fun onLoadChildren(parent: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        val talk = MediaDescription.Builder().setMediaId(TALK).setTitle("Talk to Crumpet").setSubtitle("Or say \"hey Crumpet\"").setIconBitmap(cover()).build()
        result.sendResult(if (parent == ROOT) mutableListOf(MediaBrowser.MediaItem(talk, MediaBrowser.MediaItem.FLAG_PLAYABLE)) else mutableListOf())
    }

    private val buttons = object : MediaSession.Callback() {
        override fun onPlay() {
            // Playing from this moment: Android Auto shows whichever app it sees begin, and Spotify would take his place.
            if (player != null) {
                pressed?.cancel()
                pressed = scope.launch { delay(STARTING_MS * 2); pressed = null; show() }
                show()
            }
            pass { play() }
        }
        override fun onPause() {
            pressed?.cancel()
            pass { pause() }
        }
        override fun onStop() = pass { pause() }
        override fun onSkipToNext() = pass { skipToNext() }
        override fun onSkipToPrevious() = pass { skipToPrevious() }
        override fun onSeekTo(pos: Long) = pass { seekTo(pos) }
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) { if (mediaId == TALK) talk() }
        override fun onCustomAction(action: String, extras: Bundle?) { if (action == TALK) talk() }
    }

    private fun pass(what: MediaController.TransportControls.() -> Unit) {
        player?.transportControls?.what()
    }

    /** As tapping his face: he listens, or stops what he's doing. */
    private fun talk() {
        when (onTap(Ear.conversing.value, VoiceSession.state.value)) {
            Tap.Stop -> { Ear.dismiss(); VoiceSession.interrupt() }
            Tap.Listen -> if (CrumpetInteractionService.hasMic(this)) {
                Ear.hold(applicationContext, Ear.Holder.Car)
                Ear.summon()
                // Held for this conversation only: whether he listens for his name is the user's own setting.
                scope.launch {
                    delay(STARTING_MS)
                    Ear.conversing.first { !it }
                    Ear.release(Ear.Holder.Car)
                }
            }
        }
    }

    private fun follow(all: List<MediaController> = runCatching { players.getActiveSessions(reader) }.getOrDefault(emptyList())) {
        val others = all.filter { it.packageName != packageName }
        // The one making a noise, else the last one he showed, else the one Android puts first.
        val now = others.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: others.firstOrNull { it.sessionToken == player?.sessionToken } ?: others.firstOrNull { it.metadata != null }
        if (now?.sessionToken != player?.sessionToken) {
            player?.unregisterCallback(playing)
            player = now?.also { it.registerCallback(playing) }
        }
        show()
    }

    private fun mask(seconds: Int) {
        maskEnds?.cancel()
        masked = seconds > 0
        if (masked) maskEnds = scope.launch { delay(seconds * 1000L); masked = false; show() }
        show()
    }

    private fun show() {
        val song = player?.metadata
        val state = player?.playbackState
        val title = song?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: song?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val by = song?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: song?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title ?: "Crumpet")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, look.words ?: by ?: if (title == null) "Say \"hey Crumpet\"" else "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, song?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: -1)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover())
            .build())
        val can = (state?.actions ?: 0) and PASSED_ON
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(can or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
            // Paused rather than nothing: with nothing, Android Auto won't show him at all.
            .setState(if (pressed?.isActive == true) PlaybackState.STATE_PLAYING else state?.state?.takeIf { it != PlaybackState.STATE_NONE && it != PlaybackState.STATE_STOPPED && it != PlaybackState.STATE_ERROR } ?: PlaybackState.STATE_PAUSED,
                state?.position ?: 0, state?.playbackSpeed ?: 0f, state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime())
            .addCustomAction(PlaybackState.CustomAction.Builder(TALK, if (look == Look.Resting) "Talk to Crumpet" else "Stop",
                if (look == Look.Resting) R.drawable.ic_pip_mic else R.drawable.ic_pip_stop).build())
            .build())
    }

    private fun cover(): Bitmap = (if (masked) look.masked else look.picture).let { covers.getOrPut(it) { BitmapFactory.decodeResource(resources, it) } }

    private companion object {
        const val TAG = "CarMedia"
        const val ANDROID_AUTO = "com.google.android.projection.gearhead"
        const val ROOT = "crumpet"
        const val TALK = "talk"
        const val STARTING_MS = 1_500L
        const val PASSED_ON = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
    }
}

/** What he looks like there, and the word under the song while he's busy. Stills from the brain's crumpet/character/reference. */
enum class Look(val picture: Int, val masked: Int, val words: String?) {
    Resting(R.drawable.car_resting, R.drawable.car_private_resting, null),
    Listening(R.drawable.car_listening, R.drawable.car_private_listening, "Listening…"),
    Thinking(R.drawable.car_thinking, R.drawable.car_private_resting, "Thinking…"),
    Speaking(R.drawable.car_speaking, R.drawable.car_private_resting, "Talking…"),
}

fun lookOf(hearing: Boolean, state: VoiceState) = when {
    hearing || state == VoiceState.Recording -> Look.Listening
    state == VoiceState.Thinking -> Look.Thinking
    state == VoiceState.Speaking -> Look.Speaking
    else -> Look.Resting
}
