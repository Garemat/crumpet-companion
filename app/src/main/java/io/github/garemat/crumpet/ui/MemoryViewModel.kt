package io.github.garemat.crumpet.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.garemat.crumpet.data.MemoryAct
import io.github.garemat.crumpet.data.MemoryMap
import io.github.garemat.crumpet.data.MemoryNote
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What he knows about the user. It lives on the PC and is only looked at here: nothing is stored on the phone. */
class MemoryViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val _map = MutableStateFlow<MemoryMap?>(null)
    val map = _map.asStateFlow()
    /** What the last change came to, or what went wrong. */
    private val _said = MutableStateFlow<String?>(null)
    val said = _said.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    fun refresh() = viewModelScope.launch {
        val got = attempt { base, token -> Net.memory(base, token) }
        if (got == null) _said.value = "Can't reach Crumpet. This needs WireGuard on and your PC awake."
        else if (!_busy.value) { _map.value = got; _said.value = null }
    }

    fun change(note: MemoryNote, what: String, value: String = "") = send(note.id, MemoryAct(what, note.stamp, value))

    fun add(text: String) = send(0, MemoryAct("add", "", text))

    fun undo(id: Int) = send(id, MemoryAct("undo", "", ""))

    fun clearSaid() { _said.value = null }

    private fun send(id: Int, act: MemoryAct) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val got = attempt { base, token -> Net.memoryAct(base, token, id, act) }
            _busy.value = false
            if (got == null) _said.value = "I didn't hear back, so check whether that went through."
            else { _map.value = got; _said.value = got.said.ifBlank { null } }
        }
    }

    private suspend fun attempt(call: suspend (String, String) -> MemoryMap): MemoryMap? = try {
        val (base, token, _) = prefs.config()
        if (base.isBlank() || token.isBlank()) null else call(base, token)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
