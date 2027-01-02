package io.github.garemat.crumpet.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.garemat.crumpet.audio.TtsPlayer
import io.github.garemat.crumpet.data.InboxButton
import io.github.garemat.crumpet.data.InboxCard
import io.github.garemat.crumpet.data.InboxState
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import io.github.garemat.crumpet.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What's waiting for a yes or no. Never stored on the phone: it's other people's words, and old buttons are no use. */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    private val _state = MutableStateFlow<InboxState?>(null)  // null = not fetched yet
    val state = _state.asStateFlow()
    private val _said = MutableStateFlow<String?>(null)
    val said = _said.asStateFlow()
    /** The card or switch being dealt with; its buttons wait. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()

    /** How much of an app has come down, 0 to 1; null when none is. */
    private val _fetched = MutableStateFlow<Float?>(null)
    val fetched = _fetched.asStateFlow()

    init {
        viewModelScope.launch { Net.connected.collect { if (it) refresh() } }
        viewModelScope.launch { Net.frames.collect { if (it.type == "push" || it.type == "reply") refresh() } }
    }

    fun refresh() = viewModelScope.launch {
        if (_busy.value != null) return@launch  // its answer carries the new list
        val got = attempt { base, token -> Net.inbox(base, token) } ?: return@launch
        if (_busy.value == null) _state.value = got
    }

    fun press(card: InboxCard, button: InboxButton, words: String = "") = change(card.id) { base, token ->
        Net.inboxPress(base, token, card, button, words)
    }

    fun flip(id: String, on: Boolean) = change(id) { base, token -> Net.inboxSwitch(base, token, id, on) }

    /** Fetch the app a card offers, then Android asks about installing it. */
    fun install(card: InboxCard, file: String) {
        if (_busy.value != null) return
        _busy.value = card.id
        _said.value = null
        _fetched.value = 0f
        viewModelScope.launch {
            try {
                val (base, token, _) = prefs.config()
                val context = getApplication<Application>()
                Updater.install(context, Updater.downloadApp(context, base, token, file) { _fetched.value = it })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _said.value = "I couldn't download that app. Try again in a minute."
            } finally {
                _fetched.value = null
                _busy.value = null
            }
        }
    }

    /** What the user said, as it was recorded. */
    fun play(card: InboxCard) = viewModelScope.launch {
        val sound = attempt { base, token -> Net.inboxSound(base, token, card.id) }
        if (sound == null) _said.value = "I couldn't get that recording." else TtsPlayer.play(getApplication(), sound) {}
    }

    fun cantOpen() { _said.value = "This version of the app can't open that. Look for an update in Settings." }

    fun clearSaid() { _said.value = null }

    private fun change(id: String, call: suspend (String, String) -> InboxState) {
        if (_busy.value != null) return
        _busy.value = id
        _said.value = null
        viewModelScope.launch {
            val got = attempt(call)
            _busy.value = null
            if (got != null) {
                _state.value = got
                _said.value = got.said.ifBlank { null }
                if (got.open.isNotBlank()) LiveActivity.open(getApplication(), got.open)
            } else {
                // It may have got there: only the fresh list knows.
                _said.value = "I didn't hear back, so check whether that went through."
                refresh()
            }
        }
    }

    private suspend fun <T> attempt(call: suspend (String, String) -> T): T? = try {
        val (base, token, _) = prefs.config()
        if (base.isBlank() || token.isBlank()) null else call(base, token)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
