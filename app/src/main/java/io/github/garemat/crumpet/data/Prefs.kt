package io.github.garemat.crumpet.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.garemat.crumpet.notify.NotificationPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

// A damaged file starts afresh (pair again) rather than crashing the app on every launch.
private val Context.dataStore by preferencesDataStore(
    name = "crumpet", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Pairing config + per-type sync watermarks. No brain secrets live here beyond the gateway token. */
class Prefs(private val context: Context) {
    private val URL = stringPreferencesKey("server_url")
    private val TOKEN = stringPreferencesKey("token")
    // Epoch millis; read HC since this. Renamed once so every phone re-sends its history: part-day totals had replaced real ones.
    private val WATERMARK = longPreferencesKey("sync_watermark_whole_days")
    private val SENT_IMAGES = stringPreferencesKey("sent_images")  // JSON list of SentImage (local only)
    private val INBOX_FILES = stringPreferencesKey("inbox_files")  // JSON list of InboxFile (received files)
    private val CHAT_CACHE = stringPreferencesKey("chat_cache")    // JSON list of ChatLine (offline view)
    private val OUTBOX = stringPreferencesKey("chat_outbox")       // JSON list of QueuedMsg (undelivered)
    private val CAL_CACHE = stringPreferencesKey("cal_cache")      // JSON list of CalEvent (the synced window)
    private val CAL_SYNCED = longPreferencesKey("cal_synced")      // epoch millis of the last good sync
    private val CAL_OUTBOX = stringPreferencesKey("cal_outbox")    // JSON list of CalMutation (unsent writes)
    private val CAL_NOTE = stringPreferencesKey("cal_note")        // last sync problem, "" when fine
    private val ALWAYS_LISTEN = booleanPreferencesKey("always_listen")
    private val NOTIF_OUT = stringSetPreferencesKey("notifications_left_out")
    private val NOTIF_CHECKED = booleanPreferencesKey("notifications_left_out_has_molly")
    private val NOTIF_LOCKED = booleanPreferencesKey("notifications_while_locked")
    private val WORK_CALENDAR = longPreferencesKey("work_calendar")  // its id on this phone (sync/WorkCalendar)
    private val json = Json { ignoreUnknownKeys = true }

    val serverUrl: Flow<String> = context.dataStore.data.map { it[URL] ?: "" }
    val token: Flow<String> = context.dataStore.data.map { it[TOKEN] ?: "" }
    /** Listen for the wake word around the clock (assist/ListenService). */
    val alwaysListen: Flow<Boolean> = context.dataStore.data.map { it[ALWAYS_LISTEN] ?: false }
    /** Packages whose notifications he never reads or keeps (notify/NotificationReader). Everything else, he may. */
    val notificationsLeftOut: Flow<Set<String>> = context.dataStore.data.map { NotificationPolicy.leftOut(it[NOTIF_OUT], it[NOTIF_CHECKED] == true) }
    val notificationsWhileLocked: Flow<Boolean> = context.dataStore.data.map { it[NOTIF_LOCKED] ?: false }
    val watermark: Flow<Long> = context.dataStore.data.map { it[WATERMARK] ?: 0L }

    suspend fun setPairing(url: String, token: String) {
        context.dataStore.edit { it[URL] = url.trim().trimEnd('/'); it[TOKEN] = token.trim() }
    }

    suspend fun workCalendar(): Long? = context.dataStore.data.first()[WORK_CALENDAR]

    suspend fun setWorkCalendar(id: Long?) {
        context.dataStore.edit { if (id == null) it.remove(WORK_CALENDAR) else it[WORK_CALENDAR] = id }
    }

    suspend fun setAlwaysListen(on: Boolean) {
        context.dataStore.edit { it[ALWAYS_LISTEN] = on }
    }

    suspend fun setNotificationsLeftOut(pkg: String, out: Boolean) {
        context.dataStore.edit { p ->
            val now = NotificationPolicy.leftOut(p[NOTIF_OUT], p[NOTIF_CHECKED] == true)
            p[NOTIF_CHECKED] = true
            p[NOTIF_OUT] = if (out) now + pkg else now - pkg
        }
    }

    suspend fun setNotificationsWhileLocked(on: Boolean) {
        context.dataStore.edit { it[NOTIF_LOCKED] = on }
    }

    suspend fun setWatermark(epochMillis: Long) {
        context.dataStore.edit { it[WATERMARK] = epochMillis }
    }

    /** (serverUrl, token, watermark) read once — for the sync worker / one-shot calls. */
    suspend fun config(): Triple<String, String, Long> {
        val p = context.dataStore.data.first()
        return Triple(p[URL] ?: "", p[TOKEN] ?: "", p[WATERMARK] ?: 0L)
    }

    // --- locally-stored sent images (thumbnails survive history reloads) ---
    suspend fun sentImages(): List<SentImage> {
        val raw = context.dataStore.data.first()[SENT_IMAGES] ?: return emptyList()
        return runCatching { json.decodeFromString<List<SentImage>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun addSentImage(img: SentImage) {
        val all = sentImages() + img
        val list = all.takeLast(200)  // cap so it can't grow forever
        context.dataStore.edit { it[SENT_IMAGES] = json.encodeToString(list) }
        (all - list.toSet()).flatMap { it.paths }.forEach { java.io.File(it).delete() }
    }

    /** The brain's number for what was sent at [ts], once he has answered. */
    suspend fun sentImageIs(ts: Long, row: Long) {
        val list = sentImages().map { if (it.ts == ts) it.copy(row = row) else it }
        context.dataStore.edit { it[SENT_IMAGES] = json.encodeToString(list) }
    }

    // --- received files (charts/photos Crumpet sent) — app-local like sent images ---
    suspend fun inboxFiles(): List<InboxFile> {
        val raw = context.dataStore.data.first()[INBOX_FILES] ?: return emptyList()
        return runCatching { json.decodeFromString<List<InboxFile>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun addInboxFile(file: InboxFile) {
        val all = inboxFiles() + file
        val keep = all.takeLast(60)  // cap; evicted entries also lose their local bytes
        (all - keep.toSet()).forEach { runCatching { java.io.File(it.path).delete() } }
        context.dataStore.edit { it[INBOX_FILES] = json.encodeToString(keep) }
    }

    // --- chat cache: the last ~100 lines, so opening the app offline shows the conversation ---
    suspend fun chatCache(): List<ChatLine> {
        val raw = context.dataStore.data.first()[CHAT_CACHE] ?: return emptyList()
        return runCatching { json.decodeFromString<List<ChatLine>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun setChatCache(lines: List<ChatLine>) {
        context.dataStore.edit { it[CHAT_CACHE] = json.encodeToString(lines.takeLast(100)) }
    }

    // --- persisted outbox: user messages not yet delivered to the brain. Mutations happen
    // inside a single edit{} (read-modify-write on the snapshot) so a concurrent add from the
    // ViewModel and remove from the WS drain can't lose each other's update. ---
    suspend fun outbox(): List<QueuedMsg> {
        val raw = context.dataStore.data.first()[OUTBOX] ?: return emptyList()
        return runCatching { json.decodeFromString<List<QueuedMsg>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun addToOutbox(msg: QueuedMsg) {
        context.dataStore.edit { p ->
            val cur = p[OUTBOX]?.let {
                runCatching { json.decodeFromString<List<QueuedMsg>>(it) }.getOrDefault(emptyList())
            } ?: emptyList()
            p[OUTBOX] = json.encodeToString((cur + msg).takeLast(50))
        }
    }

    suspend fun removeFromOutbox(id: Long) {
        context.dataStore.edit { p ->
            val cur = p[OUTBOX]?.let {
                runCatching { json.decodeFromString<List<QueuedMsg>>(it) }.getOrDefault(emptyList())
            } ?: emptyList()
            p[OUTBOX] = json.encodeToString(cur.filterNot { it.id == id })
        }
    }

    // --- calendar cache + outbox: the Calendar screen renders ONLY from these (offline-first);
    // CalendarSync drains the outbox to the brain and refreshes the cache window. Exposed as
    // flows so the UI reacts to worker-side syncs. Same single-edit{} RMW rule as the chat
    // outbox: a UI add and a sync-drain remove must never lose each other's update. ---

    val calEvents: Flow<List<CalEvent>> = context.dataStore.data.map { p ->
        p[CAL_CACHE]?.let {
            runCatching { json.decodeFromString<List<CalEvent>>(it) }.getOrDefault(emptyList())
        } ?: emptyList()
    }
    val calLastSync: Flow<Long> = context.dataStore.data.map { it[CAL_SYNCED] ?: 0L }
    val calNote: Flow<String> = context.dataStore.data.map { it[CAL_NOTE] ?: "" }
    val calOutboxFlow: Flow<List<CalMutation>> = context.dataStore.data.map { p ->
        decodeCalOutbox(p[CAL_OUTBOX])
    }

    /** Replace the cache with a fresh server window and stamp the sync time. */
    suspend fun setCalCache(events: List<CalEvent>) {
        context.dataStore.edit {
            it[CAL_CACHE] = json.encodeToString(events)
            it[CAL_SYNCED] = System.currentTimeMillis()
        }
    }

    /** Surface (or clear) a sync problem on the Calendar screen — e.g. the brain permanently
     *  rejected a queued mutation, which otherwise just vanishes from the pending list. */
    suspend fun setCalNote(note: String) {
        context.dataStore.edit { it[CAL_NOTE] = note }
    }

    suspend fun calOutbox(): List<CalMutation> = decodeCalOutbox(context.dataStore.data.first()[CAL_OUTBOX])

    suspend fun addToCalOutbox(m: CalMutation) {
        context.dataStore.edit { p ->
            p[CAL_OUTBOX] = json.encodeToString((decodeCalOutbox(p[CAL_OUTBOX]) + m).takeLast(50))
        }
    }

    suspend fun removeFromCalOutbox(id: Long) {
        context.dataStore.edit { p ->
            p[CAL_OUTBOX] = json.encodeToString(decodeCalOutbox(p[CAL_OUTBOX]).filterNot { it.id == id })
        }
    }

    private fun decodeCalOutbox(raw: String?): List<CalMutation> = raw?.let {
        runCatching { json.decodeFromString<List<CalMutation>>(it) }.getOrDefault(emptyList())
    } ?: emptyList()
}
