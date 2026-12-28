package io.github.garemat.crumpet.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.garemat.crumpet.data.MemoryMap
import io.github.garemat.crumpet.data.MemoryNote
import io.github.garemat.crumpet.data.MemorySheet
import io.github.garemat.crumpet.ui.MemoryViewModel
import io.github.garemat.crumpet.ui.components.TopicMap
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Lime
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.SurfaceHigh

/** Something being typed or picked for a note; [note] null = a new one. */
private data class Asking(val what: String, val note: MemoryNote?, val hint: String = "")

/** What he knows about the user: a map of topics, or the plain list, with every note there to be put right. */
@Composable
fun MemoryScreen(vm: MemoryViewModel = viewModel()) {
    val map by vm.map.collectAsStateWithLifecycle()
    val said by vm.said.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var asList by rememberSaveable { mutableStateOf(false) }
    var group by rememberSaveable { mutableStateOf("") }  // the page of the map that's open; "" is the top
    var topic by rememberSaveable { mutableStateOf<String?>(null) }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var words by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose { vm.clearSaid() } }
    val got = map
    // Either may have gone with its last note.
    val sheet = got?.sheets?.let { all -> all.firstOrNull { it.name == group } ?: all.firstOrNull() } ?: MemorySheet()
    val chosen = sheet.topics.firstOrNull { it.name == topic && !it.opens }
    fun back() { if (chosen != null) topic = null else { group = sheet.up; topic = null } }
    BackHandler(enabled = !asList && (chosen != null || sheet.name.isNotEmpty())) { back() }

    Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Memory", style = MaterialTheme.typography.displaySmall, color = Ink, modifier = Modifier.weight(1f))
            TextButton(onClick = { asking = Asking("add", null) }, enabled = got != null && !busy) { Text("Add", color = Green) }
            TextButton(onClick = { asList = !asList; vm.clearSaid() }) { Text(if (asList) "Map" else "List", color = Green) }
        }
        said?.let { s ->
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s, color = Lime, modifier = Modifier.weight(1f))
                got?.undo?.let { id -> TextButton(onClick = { vm.undo(id) }, enabled = !busy) { Text("Undo", color = Green) } }
            }
        }
        if (got == null) return@Column
        if (got.notes.isEmpty()) {
            Text("Nothing yet. He saves what matters as you talk, and sorts it overnight.", color = Muted, modifier = Modifier.padding(20.dp))
            return@Column
        }
        Places(got, place) { place = it }

        fun LazyListScope.notes(which: List<MemoryNote>) = items(which, key = { it.id }) { n ->
            Note(got, n, open == n.id, !busy, onOpen = { open = if (open == n.id) null else n.id }, onAsk = { what, hint -> asking = Asking(what, n, hint) },
                onDo = { vm.change(n, it) }, onUnlink = { vm.change(n, "unlink", "$it") },
                onGo = { other ->
                    open = other.id; words = ""
                    got.sheets.firstOrNull { s -> s.topics.any { !it.opens && it.name in other.topics } }?.let { s ->
                        group = s.name; topic = s.topics.first { !it.opens && it.name in other.topics }.name
                    }
                })
        }

        val shown = got.notes.filter { place == null || it.place == place }
        if (asList) {
            TextField(words, { words = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), singleLine = true,
                placeholder = { Text("Search") }, shape = RoundedCornerShape(14.dp), colors = TextFieldDefaults.colors(
                    focusedContainerColor = SurfaceHigh, unfocusedContainerColor = SurfaceHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ))
            val found = shown.filter { n -> words.trim().split(" ").all { w -> n.text.contains(w, true) || n.topics.any { it.contains(w, true) } } }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                if (found.isEmpty()) item { Text("Nothing like that.", color = Muted) }
                notes(found)
            }
        } else {
            TopicMap(sheet, chosen?.name, if (place == null) null else shown.flatMap { it.topics }.toSet(), {
                open = null
                if (it?.opens == true) { group = it.name; topic = null } else topic = it?.name
            }, Modifier.fillMaxWidth().weight(1f))
            if (chosen == null && sheet.name.isEmpty()) {
                Text("${got.notes.size} notes. Tap a group to open it.", color = Muted, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            } else LazyColumn(Modifier.fillMaxWidth().weight(1.3f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                val inside = chosen?.holds ?: sheet.topics.flatMap { it.holds }
                val under = shown.filter { n -> n.topics.any { it in inside } }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle((chosen?.name ?: sheet.name).replaceFirstChar { it.uppercase() }, Modifier.weight(1f))
                        TextButton(onClick = { back() }) { Text("Back", color = Green) }
                    }
                    if (under.isEmpty()) Text("Nothing here for that filter.", color = Muted)
                }
                notes(under)
            }
        }
    }

    asking?.let { a ->
        val note = a.note
        when {
            a.what == "place" && note != null -> Move(got, note, { asking = null }) { asking = null; vm.change(note, "place", it) }
            else -> Write(a, { asking = null }) { text ->
                asking = null
                if (note == null) vm.add(text) else vm.change(note, a.what, text)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Places(map: MemoryMap, chosen: String?, onChoose: (String?) -> Unit) {
    FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        map.places.forEach { p ->
            FilterChip(
                selected = chosen == p.id, onClick = { onChoose(if (chosen == p.id) null else p.id) },
                label = { Text("${p.label} ${map.notes.count { it.place == p.id }}", fontSize = 13.sp) },
                colors = FilterChipDefaults.filterChipColors(labelColor = Muted, selectedContainerColor = SurfaceHigh, selectedLabelColor = Ink),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Note(
    map: MemoryMap, n: MemoryNote, open: Boolean, enabled: Boolean, onOpen: () -> Unit, onAsk: (String, String) -> Unit, onDo: (String) -> Unit,
    onUnlink: (Int) -> Unit, onGo: (MemoryNote) -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Change it", onClick = onOpen).padding(vertical = 12.dp)) {
        Text(n.text, color = Ink)
        val kept = if (n.private) "Private, kept from Claude" else map.places.firstOrNull { it.id == n.place }?.label.orEmpty()
        Text("$kept, ${n.topics.joinToString(", ")}", color = Muted, fontSize = 13.sp)
        if (open) {
            map.links.filter { it.a == n.id || it.b == n.id }.forEach { l ->
                val other = map.notes.firstOrNull { it.id == (if (l.a == n.id) l.b else l.a) } ?: return@forEach
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Go to it") { onGo(other) }) {
                    Text("Linked: ${l.why}", color = Lime, fontSize = 14.sp)
                    Text(ellipsize(other.text, 110), color = Muted, fontSize = 14.sp)
                }
                TextButton(onClick = { onUnlink(other.id) }, enabled = enabled, contentPadding = PaddingValues(0.dp)) { Text("Unlink", color = Muted) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (n.buttons != null) n.buttons.forEach { b ->
                    TextButton(onClick = { if (b.hint.isEmpty()) onDo(b.action) else onAsk(b.action, b.hint) }, enabled = enabled) {
                        Text(b.label, color = if (b.hint.isEmpty()) Muted else Green)
                    }
                } else {
                    TextButton(onClick = { onAsk("edit", "") }, enabled = enabled) { Text("Edit", color = Green) }
                    if (!n.private) {
                        TextButton(onClick = { onAsk("place", "") }, enabled = enabled) { Text("Move", color = Green) }
                        TextButton(onClick = { onAsk("topics", "") }, enabled = enabled) { Text("Topics", color = Green) }
                    }
                    TextButton(onClick = { onDo("forget") }, enabled = enabled) { Text("Forget", color = Muted) }
                }
            }
        }
    }
    HorizontalDivider(color = SurfaceHigh)
}

@Composable
private fun Move(map: MemoryMap?, n: MemoryNote, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("When should he have this?") },
        text = {
            Column {
                map?.places?.filter { it.movable }?.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = p.id == n.place) { if (p.id == n.place) onDismiss() else onPick(p.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = p.id == n.place, onClick = null)
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(p.label, color = Ink)
                            Text(p.about, color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}

@Composable
private fun Write(a: Asking, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by rememberSaveable(a) {
        mutableStateOf(when (a.what) { "edit" -> a.note?.text.orEmpty(); "topics" -> a.note?.topics.orEmpty().joinToString(", "); else -> "" })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(when (a.what) { "edit" -> "Edit"; "topics" -> "Topics"; else -> a.hint.ifEmpty { "Something he should know" } }) },
        text = {
            Column {
                TextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = if (a.what == "topics" || a.hint.isNotEmpty()) 1 else 3, maxLines = 10)
                if (a.what == "topics") Text("With commas between them. Leave it empty and he'll file it himself.", color = Muted, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onDone(text) }, enabled = a.what == "topics" || text.isNotBlank()) { Text("Save", color = Green) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}
