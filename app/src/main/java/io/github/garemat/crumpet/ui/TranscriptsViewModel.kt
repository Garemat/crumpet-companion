package io.github.garemat.crumpet.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.garemat.crumpet.assist.TranscribeService
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.data.Transcript
import io.github.garemat.crumpet.data.TranscriptRow
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Transcripts live on the PC. Like the Inbox, nothing is stored here: they're other people's words. */
class TranscriptsViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val _rows = MutableStateFlow<List<TranscriptRow>?>(null)
    val rows = _rows.asStateFlow()
    private val _open = MutableStateFlow<Transcript?>(null)
    val open = _open.asStateFlow()
    private val _said = MutableStateFlow<String?>(null)
    val said = _said.asStateFlow()

    init {
        viewModelScope.launch { Net.frames.collect { if (it.type == "push" && _rows.value != null) refresh() } }
        viewModelScope.launch { TranscribeService.now.collect { if (_rows.value != null) refresh() } }
    }

    fun refresh() = viewModelScope.launch {
        attempt { base, token -> Net.transcripts(base, token) }?.let { _rows.value = it }
        runCatching { TranscribeService.sendLeftovers(getApplication()) }.onFailure { if (it is CancellationException) throw it }
    }

    fun start() = viewModelScope.launch {
        _said.value = null
        val id = attempt { base, token -> Net.transcriptStart(base, token) }
        if (id == null) _said.value = "Can't reach Crumpet, so there's nowhere to put it."
        else TranscribeService.start(getApplication(), id)
    }

    fun show(id: String) = viewModelScope.launch {
        _said.value = null
        _open.value = attempt { base, token -> Net.transcript(base, token, id) } ?: run { _said.value = "Couldn't fetch that one."; null }
    }

    fun close() { _open.value = null }

    fun rename(old: String, new: String) = change("rename", old, new) { id -> show(id) }

    fun delete() = change("delete") { close(); refresh() }

    private fun change(what: String, old: String = "", new: String = "", then: (String) -> Unit) = viewModelScope.launch {
        val id = _open.value?.id ?: return@launch
        if (attempt { base, token -> Net.transcriptAct(base, token, id, what, old, new) } == true) then(id)
        else _said.value = "That didn't work. Try again when you're connected."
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
