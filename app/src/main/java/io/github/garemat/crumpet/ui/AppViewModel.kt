package io.github.garemat.crumpet.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.garemat.crumpet.data.AgendaItem
import io.github.garemat.crumpet.data.CalEvent
import io.github.garemat.crumpet.data.CalMutation
import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.AttachResult
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.FileInbox
import io.github.garemat.crumpet.data.HealthSnapshot
import io.github.garemat.crumpet.data.InFrame
import io.github.garemat.crumpet.data.InboxFile
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.data.QueuedMsg
import io.github.garemat.crumpet.data.SentImage
import io.github.garemat.crumpet.data.SpotifyLogin
import io.github.garemat.crumpet.data.day
import io.github.garemat.crumpet.data.startMillis
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.health.HealthRepo
import io.github.garemat.crumpet.health.SyncWindow
import io.github.garemat.crumpet.net.Net
import io.github.garemat.crumpet.push.SpotifyWake
import io.github.garemat.crumpet.sync.CalendarSyncWorker
import io.github.garemat.crumpet.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val CHECKING = "Checking…"

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    val health = HealthRepo(app)

    val serverUrl: StateFlow<String> =
        prefs.serverUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val token: StateFlow<String> =
        prefs.token.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val connected: StateFlow<Boolean> = Net.connected
    val status: StateFlow<String> = Net.status

    private val _snapshot = MutableStateFlow(HealthSnapshot())
    val snapshot = _snapshot.asStateFlow()

    // The Calendar screen's list: the synced cache overlaid with the queued outbox — pending
    // creates show immediately (marked), pending deletes hide their rows. Renders identically
    // offline; CalendarSync refreshes the cache underneath and the flows recompose.
    val calEvents: StateFlow<List<CalEvent>> =
        combine(prefs.calEvents, prefs.calOutboxFlow) { cache, outbox ->
            val hidden = outbox.filter { it.kind == "delete" }.map { it.uid }.toSet()
            val queued = outbox.filter { it.kind == "create" }
            val queuedUids = queued.map { it.uid }.toSet()
            val today = LocalDate.now()
            (cache.filter { it.uid !in hidden && it.uid !in queuedUids } +
                queued.map { it.toCalEvent() })
                .filter { (it.day() ?: today) >= today }  // synced-away past days age out visually
                .sortedWith(compareBy({ it.start == null }, { it.start ?: "" }))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val calLastSync: StateFlow<Long> =
        prefs.calLastSync.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    val calNote: StateFlow<String> =
        prefs.calNote.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    // Home's "Up next" strip — this week, straight from the same cache (no more OS provider).
    val agenda: StateFlow<List<AgendaItem>> = calEvents.map { events ->
        val weekEnd = LocalDate.now().plusDays(7)
        val now = System.currentTimeMillis()
        events.filter { (it.day() ?: weekEnd) <= weekEnd }
            .mapNotNull { e ->
                val at = e.startMillis() ?: return@mapNotNull null
                // keep an in-progress timed event visible for an hour; all-day all day
                if (!e.allDay && at < now - 3_600_000L) null else AgendaItem(e.summary, at, e.allDay)
            }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _chat = MutableStateFlow<List<ChatLine>>(emptyList())
    val chat = _chat.asStateFlow()
    private val _thinking = MutableStateFlow(false)
    val thinking = _thinking.asStateFlow()
    // "Currently working on X" — curated milestones from the brain during long turns (sandbox
    // builds etc.). Broadcast to ALL clients, so it shows even for turns started on Discord/voice
    // — independent of [thinking], which only tracks THIS device's own in-flight message.
    private val _activity = MutableStateFlow<String?>(null)
    val activity = _activity.asStateFlow()
    // His mask. Only the brain knows where a turn goes, so it's off unless it says otherwise.
    private val _private = MutableStateFlow(false)
    val private = _private.asStateFlow()
    private var privateEnds: kotlinx.coroutines.Job? = null
    private val _syncMsg = MutableStateFlow<String?>(null)
    val syncMsg = _syncMsg.asStateFlow()

    private val _spotifyMsg = MutableStateFlow<String?>(null)
    val spotifyMsg = _spotifyMsg.asStateFlow()
    private val _spotify = MutableStateFlow(SpotifyLogin())
    val spotify = _spotify.asStateFlow()
    // PTT lives in the app-scoped VoiceSession (the face activity's PiP action shares it).
    val voiceState = VoiceSession.state
    val voiceNote = VoiceSession.note
    val hearing = VoiceSession.hearing

    // Proactive pushes shown but not yet marked read (read = user saw them in chat → dismiss elsewhere).
    private val pendingReads = mutableSetOf<Int>()
    private var chatActive = false

    // self-update
    private val _update = MutableStateFlow<Updater.Available?>(null)
    val update = _update.asStateFlow()
    private val _downloadProgress = MutableStateFlow<Float?>(null)
    val downloadProgress = _downloadProgress.asStateFlow()
    private val _updateError = MutableStateFlow<String?>(null)
    val updateError = _updateError.asStateFlow()
    private val _updateMsg = MutableStateFlow<String?>(null)
    val updateMsg = _updateMsg.asStateFlow()
    val currentVersion: String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0.0.0"
    }.getOrDefault("0.0.0")

    val paired: Boolean get() = serverUrl.value.isNotBlank() && token.value.isNotBlank()

    init {
        viewModelScope.launch {
            SpotifyWake.answer.collect { said ->
                if (said != null) {
                    SpotifyWake.answer.value = null
                    spotifyAnswered(said)
                }
            }
        }
        viewModelScope.launch { Net.frames.collect(::handleFrame) }
        viewModelScope.launch {
            // If the WS drops mid-task we may miss the clear frame; the brain replays the LIVE
            // banner on reconnect but never re-sends a clear — so drop it ourselves on disconnect.
            Net.connected.collect { up -> if (!up) { _activity.value = null; masked(0) } }
        }
        viewModelScope.launch { loadChatCache() }
        refresh()
        checkForUpdate()
    }

    /** Show the cached conversation immediately (offline-friendly open); the live `history`
     *  frame replaces it when the WS connects. Pending flags are reconciled against the real
     *  outbox — a line whose outbox entry is gone was delivered while this ViewModel was away. */
    private suspend fun loadChatCache() {
        val cached = prefs.chatCache()
        if (cached.isEmpty() || _chat.value.isNotEmpty()) return
        val stillQueued = prefs.outbox().map { it.id }.toSet()
        val reconciled = cached.map { line ->
            if (line.pending && line.id !in stillQueued) line.copy(pending = false) else line
        }
        // Files PresenceService fetched while no UI was alive aren't in the cache yet — and the
        // WS may already be connected (no reconnect → no history frame coming). Tail-append
        // those, but ONLY ones newer than the cache's newest user line (id = epoch millis) so
        // old files the 100-line cache evicted don't resurface at the bottom on every open.
        val known = reconciled.mapNotNull { it.fileId }.toSet()
        val cutoff = reconciled.maxOfOrNull { it.id } ?: 0L
        val missed = prefs.inboxFiles().filter { it.id !in known && it.ts > cutoff }.sortedBy { it.ts }
        // Don't clobber a history frame that raced us while we were reading the cache.
        if (_chat.value.isEmpty()) _chat.value = reconciled + missed.map { it.toChatLine() }
    }

    /** Update the chat state AND persist it, so the conversation survives brain/VPN downtime. */
    private fun updateChat(transform: (List<ChatLine>) -> List<ChatLine>) {
        _chat.update(transform)
        val snapshot = _chat.value
        viewModelScope.launch { prefs.setChatCache(snapshot) }
    }

    /** On opening: only looks. */
    private fun checkForUpdate() = viewModelScope.launch {
        runCatching { withContext(Dispatchers.IO) { Updater.check(currentVersion) } }.onSuccess { _update.value = it }
    }

    /** Asked for by hand: look, download, and open the installer, in one go. */
    fun updateNow(context: android.content.Context) = viewModelScope.launch {
        if (_updateMsg.value == CHECKING || _downloadProgress.value != null) return@launch
        _updateMsg.value = CHECKING
        val found = runCatching { withContext(Dispatchers.IO) { Updater.check(currentVersion) } }
        found.onSuccess { _update.value = it }
        _updateMsg.value = when {
            found.isFailure -> "Couldn't reach GitHub to check. Try again in a bit."
            found.getOrNull() == null -> "You're up to date."
            else -> null
        }
        if (found.getOrNull() != null) downloadAndInstall(context)
    }

    fun downloadAndInstall(context: android.content.Context) = viewModelScope.launch {
        val avail = _update.value ?: return@launch
        if (_downloadProgress.value != null) return@launch
        _updateError.value = null
        _downloadProgress.value = 0f
        runCatching {
            val apk = withContext(Dispatchers.IO) {
                Updater.download(context, avail.tag) { _downloadProgress.value = it }
            }
            Updater.install(context, apk)
        }.onFailure { e -> _updateError.value = "Update failed: ${e.message?.take(100) ?: "unknown error"}" }
        _downloadProgress.value = null
    }

    fun refresh() = viewModelScope.launch {
        _snapshot.value = withContext(Dispatchers.IO) { runCatching { health.todaySnapshot() }.getOrDefault(HealthSnapshot()) }
        CalendarSyncWorker.kick(getApplication())  // cache renders regardless; this freshens it
    }

    // --- calendar writes: persist to the outbox FIRST (optimistic row appears via the flows),
    // then kick the sync — same persist-then-wake pattern as sendChat. The uid is OURS so the
    // brain's PUT-by-uid makes any replay idempotent. ---

    fun addCalendarEvent(
        summary: String, start: String, end: String = "", allDay: Boolean = false,
        notes: String = "", repeat: String = "", repeatDays: List<String> = emptyList(),
        repeatUntil: String = "",
    ) {
        if (summary.isBlank() || start.isBlank()) return
        val id = System.currentTimeMillis()
        viewModelScope.launch {
            prefs.addToCalOutbox(
                CalMutation(
                    id = id, kind = "create", uid = "$id-${java.util.UUID.randomUUID()}@crumpet-app",
                    summary = summary.trim(), start = start, end = end, allDay = allDay,
                    notes = notes.trim(), repeat = repeat, repeatDays = repeatDays,
                    repeatUntil = repeatUntil,
                ),
            )
            CalendarSyncWorker.kick(getApplication())
        }
    }

    /** Removes the event (a recurring uid removes the whole series — the sheet warns). A queued
     *  not-yet-synced create is simply pulled back out of the outbox instead. */
    fun deleteCalendarEvent(uid: String) = viewModelScope.launch {
        val queued = prefs.calOutbox().firstOrNull { it.kind == "create" && it.uid == uid }
        if (queued != null) {
            prefs.removeFromCalOutbox(queued.id)
        } else {
            prefs.addToCalOutbox(CalMutation(id = System.currentTimeMillis(), kind = "delete", uid = uid))
            CalendarSyncWorker.kick(getApplication())
        }
    }

    fun clearCalNote() = viewModelScope.launch { prefs.setCalNote("") }

    fun syncNow() = viewModelScope.launch {
        _syncMsg.value = "Syncing…"
        val msg = withContext(Dispatchers.IO) {
            val (base, tok, _) = prefs.config()
            when {
                base.isBlank() || tok.isBlank() -> "Not connected to Crumpet yet."
                !health.available -> "Health Connect isn't available on this device."
                !health.hasAnyPermission() -> "Health Connect isn't allowed yet. See the top of Settings."
                else -> runCatching {
                    // Per-type sync: run with what's granted, and NAME what isn't — a missing
                    // grant should be visible here, not a silent gap in the data.
                    val missing = health.missingTypes()
                    val note = if (missing.isEmpty()) ""
                               else " Not synced (permission off): ${missing.joinToString(", ")} . See the top of Settings."
                    val records = health.recentRecords(SyncWindow.days(prefs.config().third))
                    if (records.isEmpty())
                        "Read 0 records from Health Connect — nothing's being written there yet (check the source apps, e.g. MyFitnessPal → Health Connect).$note"
                    else {
                        val c = Net.ingest(base, tok, records).counts
                        prefs.setWatermark(System.currentTimeMillis())  // a success, like the worker's
                        val parts = listOf("nutrition", "weight", "steps", "sleep", "workouts")
                            .mapNotNull { k -> c[k]?.takeIf { it > 0 }?.let { "$it $k" } }
                        "Synced ${records.size} record(s)" +
                            (if (parts.isEmpty()) " (all up to date)." else ": ${parts.joinToString(", ")}.") + note
                    }
                }.getOrElse { e -> "Sync failed: ${e.message?.take(90) ?: "unknown error"}" }
            }
        }
        _syncMsg.value = msg
        refresh()
    }

    // The older message, or the Inbox card, being replied to, until something is sent.
    private val _replying = MutableStateFlow<About?>(null)
    val replying = _replying.asStateFlow()

    fun replyTo(about: About?) { _replying.value = about }

    private fun takeReply(): About? = _replying.value.also { _replying.value = null }

    /** He couldn't use what was said to a card: carry on with it, unless they've moved on. */
    private fun still(about: About?) { if (about != null && _replying.value == null) _replying.value = about }

    fun toggleVoice() = VoiceSession.toggle(getApplication(), ::takeReply)

    fun lookAtSpotify() = viewModelScope.launch {
        val (base, tok, _) = prefs.config()
        if (base.isBlank() || tok.isBlank()) return@launch
        runCatching { withContext(Dispatchers.IO) { Net.spotify(base, tok) } }.onSuccess { _spotify.value = it }
    }

    /** Spotify's page, for the browser. The brain makes it, and it's asked afresh: an old one no longer works after a renewal. */
    fun openSpotify(open: (String) -> Unit) = viewModelScope.launch {
        _spotifyMsg.value = null
        val (base, tok, _) = prefs.config()
        val page = runCatching { withContext(Dispatchers.IO) { Net.spotify(base, tok) } }.getOrNull()?.page
        when {
            page == null -> _spotifyMsg.value = "Can't reach Crumpet, and he has to be there for this."
            !SpotifyWake.isPage(page) -> _spotifyMsg.value = "He isn't set up for Spotify yet."
            else -> runCatching { open(page) }.onFailure { _spotifyMsg.value = "There's no browser to open Spotify's page in." }
        }
    }

    /** Back from that page: the brain signs in. */
    private suspend fun spotifyAnswered(answer: String) {
        val got = runCatching { SpotifyWake.read(answer) }.getOrNull()
        if (got == null) {
            _spotifyMsg.value = "Spotify wasn't approved. Tap to try again."
            return
        }
        _spotifyMsg.value = "Signing in to Spotify…"
        val (base, tok, _) = prefs.config()
        val (ok, said) = runCatching { withContext(Dispatchers.IO) { Net.spotifyAnswer(base, tok, got.first, got.second) } }
            .getOrElse { false to "Couldn't reach Crumpet to finish. Try again." }
        if (!ok) {
            _spotifyMsg.value = said
            return
        }
        lookAtSpotify()
        _spotifyMsg.value = said
    }

    /** The whole of a thread, or null if he can't be reached: then there's only what's in the chat. */
    suspend fun thread(first: Long): List<HistMsg>? {
        val (base, tok, _) = prefs.config()
        return runCatching { withContext(Dispatchers.IO) { Net.thread(base, tok, first) } }.getOrNull()
    }

    fun sendChat(text: String) {
        if (text.isBlank()) return
        val id = System.currentTimeMillis()
        val about = takeReply()
        updateChat { it + ChatLine(fromCrumpet = false, text = text, id = id, pending = true, about = about) }
        viewModelScope.launch {
            prefs.addToOutbox(QueuedMsg(id, text, id, about))  // persist FIRST …
            Net.notifyQueued()                          // … then wake the sender
        }
    }

    /** Send a picked file (photo / PDF / doc) to /attach with optional caption, and show the reply.
     *  Images are also copied into app-local storage so their thumbnail shows in chat (never synced
     *  from the brain). The local copy is keyed by the exact user-text the brain echoes in history,
     *  so the thumbnail re-attaches after a reconnect/history reload. */
    fun sendAttachment(uri: android.net.Uri, caption: String) = viewModelScope.launch {
        val ctx = getApplication<Application>()
        val resolver = ctx.contentResolver
        val name = queryName(ctx, uri)
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val isImage = mime.startsWith("image/")

        val bytes = withContext(Dispatchers.IO) {
            runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        }
        if (bytes == null) {
            updateChat { it + ChatLine(true, "Couldn't read that file, sorry.") }
            return@launch
        }
        val about = takeReply()  // not before it's known to be going

        var localPath: String? = null
        if (isImage) {
            localPath = withContext(Dispatchers.IO) { saveLocalImage(ctx, bytes) }
            // Marker = exactly what the brain logs for this turn, so history reload can re-match.
            val marker = if (caption.isBlank()) "[+1 image(s)]" else "$caption [+1 image(s)]"
            localPath?.let { prefs.addSentImage(SentImage(marker, it, System.currentTimeMillis())) }
        }

        val id = System.currentTimeMillis()
        updateChat {
            it + ChatLine(
                id = id,
                fromCrumpet = false,
                text = if (isImage) caption else (caption.ifBlank { "Sent" }) + " 📎 $name",
                imageUri = localPath,
                at = System.currentTimeMillis(),
                about = about,
            )
        }
        _thinking.value = true
        val got = withContext(Dispatchers.IO) {
            runCatching {
                val (base, tok, _) = prefs.config()
                Net.attach(base, tok, caption, name, mime, bytes, about)
            }.getOrElse { e -> AttachResult(false, "Couldn't send that attachment: ${e.message?.take(80) ?: "error"}") }
        }
        _thinking.value = false
        updateChat { Threads.answered(it, got.reply, id, got.row, got.thread, System.currentTimeMillis()) }
        still(got.still)
    }

    private fun saveLocalImage(ctx: android.content.Context, bytes: ByteArray): String? = runCatching {
        val dir = java.io.File(ctx.filesDir, "sent").apply { mkdirs() }
        val f = java.io.File(dir, "${java.util.UUID.randomUUID()}.img")
        f.writeBytes(bytes)
        f.absolutePath
    }.getOrNull()

    /** sqlite datetime('now') from conversation_log — UTC "YYYY-MM-DD HH:MM:SS" → epoch millis. */
    internal fun parseTs(ts: String?): Long? = runCatching {
        java.time.LocalDateTime.parse(ts!!.trim().replace(" ", "T"))
            .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
    }.getOrNull()

    /** Copy a received file into the system Downloads (tap action on non-image file bubbles;
     *  images are already visible inline). MediaStore.Downloads needs API 29+. */
    fun saveToDownloads(line: ChatLine) = viewModelScope.launch {
        val ctx = getApplication<Application>()
        val toast: (String) -> Unit = { msg ->
            android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            toast("Saving needs Android 10+"); return@launch
        }
        val src = line.imageUri
            ?: prefs.inboxFiles().firstOrNull { it.id == line.fileId }?.path
            ?: run { toast("That file isn't on this device any more."); return@launch }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, line.fileName ?: "crumpet-file")
                    put(android.provider.MediaStore.Downloads.MIME_TYPE,
                        line.mime ?: "application/octet-stream")
                }
                val uri = ctx.contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values,
                ) ?: return@runCatching false
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    java.io.File(src).inputStream().use { it.copyTo(out) }
                } != null
            }.getOrDefault(false)
        }
        toast(if (ok) "Saved to Downloads" else "Couldn't save the file")
    }

    private fun queryName(ctx: android.content.Context, uri: android.net.Uri): String {
        var name = "file"
        runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i)?.let { name = it }
            }
        }
        return name
    }

    fun savePairing(url: String, tokenValue: String) = viewModelScope.launch {
        prefs.setPairing(url, tokenValue)
    }

    /** Chat screen visibility — when visible, proactive pushes are immediately "read". */
    fun setChatActive(active: Boolean) {
        chatActive = active
        if (active) flushReads()
    }

    private fun flushReads() {
        if (pendingReads.isEmpty()) return
        val nm = androidx.core.app.NotificationManagerCompat.from(getApplication())
        pendingReads.forEach { id -> Net.read(id); nm.cancel(id) }  // dismiss elsewhere + locally
        pendingReads.clear()
    }

    private fun masked(seconds: Int) {
        privateEnds?.cancel()
        _private.value = seconds > 0
        if (seconds > 0) privateEnds = viewModelScope.launch { kotlinx.coroutines.delay(seconds * 1000L); _private.value = false }
    }

    private suspend fun handleFrame(f: InFrame) {
        when (f.type) {
            "reply" -> f.text?.let { t ->
                updateChat { Threads.answered(it, t, f.to, f.row, f.thread, System.currentTimeMillis()) }
                still(f.still)
            }
            "push" -> f.text?.let { t ->
                updateChat { it + ChatLine(true, t, at = System.currentTimeMillis(), about = f.about, row = f.row, thread = f.thread) }
                f.pushId?.let { id -> if (chatActive) { Net.read(id) } else pendingReads.add(id) }
            }
            // A file offer (chart/photos/preview). Fetch-and-store via the shared inbox
            // (PresenceService may win the race; either way we get the stored file back),
            // then show it — unless it's a re-offer of something already in the thread.
            "file" -> f.fileId?.let { id ->
                viewModelScope.launch {
                    val file = FileInbox.obtain(
                        getApplication(), prefs,
                        id, f.name ?: "file", f.caption ?: "", f.mime ?: "application/octet-stream",
                    ) ?: return@launch  // fetch failed — the brain re-offers on next reconnect
                    updateChat { lines ->
                        if (lines.any { it.fileId == file.id }) lines else lines + file.toChatLine()
                    }
                }
            }
            "received" -> f.sentId?.let { id -> updateChat { Outgoing.received(it, id, f.text, f.again, f.about) } }
            "state" -> _thinking.value = f.value == "thinking"
            "private" -> masked(f.seconds ?: 0)
            "activity" -> _activity.value = f.text?.takeIf { it.isNotBlank() }  // null/blank clears
            "live" -> f.liveId?.let { id -> updateChat { lines -> LiveChat.add(lines, id, f.user, f.reply, f.source) } }
            // A turn finished on ANOTHER channel (Discord/voice/another device) — append it live
            // so the one thread stays current without waiting for a reconnect's history sync.
            // (The brain never sends us our own turns: the asker only gets `reply`.)
            "exchange" -> updateChat { lines -> LiveChat.finish(lines, f.liveId, f.user, f.reply, f.source, f.about, System.currentTimeMillis(), f.row, f.thread, f.to) }
            "history" -> f.messages?.let { hs ->
                // Re-attach locally-stored image thumbnails to the user's image-send lines (the
                // brain echoes them as "<caption> [+N image(s)]"). Match each stored image once,
                // and strip the marker for display so it reads as a clean caption + thumbnail.
                val sent = prefs.sentImages().toMutableList()
                val fromServer = hs.map { m ->
                    val crumpet = m.role == "crumpet"
                    if (!crumpet && "[+" in m.text && "image(s)]" in m.text) {
                        val i = sent.indexOfFirst { it.marker == m.text }
                        if (i >= 0) {
                            val img = sent.removeAt(i)
                            val cleaned = m.text.substringBeforeLast(" [+").substringBeforeLast("[+").trim()
                            return@map ChatLine(false, cleaned, m.source, imageUri = img.path, at = parseTs(m.ts) ?: 0L, about = m.about, row = m.row, thread = m.thread)
                        }
                    }
                    ChatLine(crumpet, m.text, m.source, at = parseTs(m.ts) ?: 0L, about = m.about, row = m.row, thread = m.thread)
                }
                // Received files are app-local too (history can't carry them) — weave them back
                // in by time. Server ts is sqlite UTC "YYYY-MM-DD HH:MM:SS"; files older than
                // the history window stay out (they've scrolled away with their conversation).
                val serverTs = hs.map { parseTs(it.ts) }
                val cutoff = serverTs.firstOrNull { it != null }
                val files = prefs.inboxFiles()
                    .filter { cutoff == null || it.ts >= cutoff }.sortedBy { it.ts }
                val merged = mutableListOf<ChatLine>()
                var fi = 0
                fromServer.forEachIndexed { i, line ->
                    val ts = serverTs[i]
                    while (fi < files.size && ts != null && files[fi].ts <= ts) {
                        merged += files[fi++].toChatLine()
                    }
                    merged += line
                }
                while (fi < files.size) merged += files[fi++].toChatLine()
                // Server history is the truth, but it can't know about messages still queued in
                // the outbox — keep those visible (pending) at the tail instead of dropping them.
                val queued = prefs.outbox()
                updateChat { shown -> Outgoing.afterHistory(merged, shown, queued) }
            }
        }
    }
}
