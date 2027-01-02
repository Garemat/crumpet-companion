package io.github.garemat.crumpet.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One record shipped to the brain's POST /health/ingest. Shape matches core/health_ingest.py. */
@Serializable
data class HealthRecord(
    val type: String,                 // nutrition | weight | bodyfat | steps | sleep | workout
    val day: String? = null,          // "YYYY-MM-DD" for daily aggregates
    val calories: Double? = null,
    val protein: Double? = null,
    val carbs: Double? = null,
    val fat: Double? = null,
    val value: Double? = null,        // weight / bodyfat / steps
    val unit: String? = null,
    val minutes: Double? = null,      // sleep
    val uid: String? = null,          // workout dedupe key (Health Connect record id)
    val title: String? = null,
    val detail: String? = null,
    val at: String? = null,           // workout local time "YYYY-MM-DD HH:MM"
)

@Serializable
data class IngestBatch(val records: List<HealthRecord>)

@Serializable
data class IngestResult(val ok: Boolean = false, val counts: Map<String, Int> = emptyMap())

/** POST /presence body/response — events are geo.PresenceEvent (labels + town only). */
@Serializable
data class PresenceBatch(val events: List<io.github.garemat.crumpet.geo.PresenceEvent>)

@Serializable
data class PresenceResult(val ok: Boolean = false, val counts: Map<String, Int> = emptyMap())

@Serializable
data class AttachResult(val ok: Boolean = false, val reply: String = "", val row: Long = 0L, val thread: Long = 0L, val still: About? = null)

/** POST /voice response. [ok]=false + [error] covers the brain's junk-transcript guard
 *  ("nothing heard"); [ttsId] is null when synthesis failed (text reply still stands).
 *  [stream]=true (a `?stream=pcm` turn on a new-enough brain) means the response came
 *  back BEFORE the brain turn ran: [reply] is absent (the text lands via the exchange
 *  frame) and [ttsId] is a live raw-PCM stream that starts mid-generation — play it
 *  with PcmStreamPlayer, not the WAV path. An old brain never sets it (default false). */
@Serializable
data class VoiceResult(
    val ok: Boolean = false,
    val heard: String = "",
    val reply: String? = null,
    @SerialName("tts_id") val ttsId: String? = null,
    val stream: Boolean = false,
    val error: String? = null,
    // The brain's shared conversation policy said the user closed the chat ("no follow up").
    // The hands-free loop stands down instead of waiting out the follow-up window.
    // The question was about the screen: post the screenshot to /voice/screen/<this> to continue.
    /** Not clearly the user's voice, and the phone is locked: once it isn't, post to /voice/unlocked/<this> for the answer. */
    @SerialName("need_unlock") val needUnlock: String? = null,
    /** He was asked to transcribe: once he has said so, record under this id ([TranscribeService]). */
    val transcribe: String? = null,
    @SerialName("need_screen") val needScreen: String? = null,
    @SerialName("end_conversation") val endConversation: Boolean = false,
)

/** [verdict]: "more" | "done" | "nobody". Empty from a brain that doesn't do this. */
@Serializable
data class EarResult(val verdict: String = "", val words: String = "")

// ---- chat gateway frames (mirror crumpet/gateway/chat_ws.py) ----
@Serializable
data class OutMessage(val type: String = "message", val id: Long, val text: String, val about: About? = null)

/** The older message one replies to. The brain looks it up by this (its `core/quote.py`) and decides who may see it.
 *  [cut]: there was more of it. [at]: roughly when, for telling two the same apart.
 *  [card] set = not a message but that Inbox card, whose button [action] was pressed; [text] is its title. */
@Serializable
data class About(
    val text: String = "",
    val mine: Boolean = false,
    val at: Long = 0L,
    val file: String = "",
    val picture: Boolean = false,
    val cut: Boolean = false,
    val card: String = "",
    @SerialName("do") val action: String = "",
)

@Serializable
data class InFrame(
    val type: String,
    val text: String? = null,
    val value: String? = null,
    // "id" is OVERLOADED on the wire: an Int for push/dismiss frames, a String handle for
    // file frames — so it's held as a raw primitive and read through pushId/fileId below.
    val id: JsonPrimitive? = null,
    val messages: List<HistMsg>? = null,
    val seconds: Int? = null,                  // private: how much longer what's said stays at home (0: it doesn't)
    val phase: String? = null,                 // activity milestone phase (plan/build/review/pr/…)
    val source: String? = null,                // exchange: originating channel (discord/voice:…/app)
    val user: String? = null,                  // exchange: the user side of the completed turn
    val reply: String? = null,                 // exchange: Crumpet's side of the completed turn
    val name: String? = null,                  // file: original filename
    val caption: String? = null,               // file: Crumpet's caption
    val mime: String? = null,                  // file: content type
    val size: Long? = null,                    // file: bytes
    val verb: String? = null,                  // action: navigate | media | wake_spotify (ActionRunner's table)
    val query: String? = null,                 // action navigate: destination (plain text, never a URI)
    val screen: String? = null,                // push: where tapping it should land (a MainActivity route)
    val control: String? = null,               // action media: play | pause | next | prev
    val about: About? = null,                  // exchange: the older message the user's side replies to. push: the one it's news about
    val to: Long? = null,                      // reply / exchange: the outbox id of the message it answers
    val row: Long = 0L,                        // reply / exchange / push: see ChatLine
    val thread: Long = 0L,
    val saying: String? = null,                // live: the sentence he says next...
    val at: Long = 0,                          // ...and the samples of sound before it
    val still: About? = null,                  // reply: he couldn't use what was said to that card, so the next message is for it too
    val again: Boolean = false,                // received: he had it already, from before the connection dropped
) {
    val pushId: Int? get() = id?.intOrNull                              // push / dismiss frames
    val sentId: Long? get() = id?.longOrNull                            // received frames: the outbox id
    val fileId: String? get() = id?.takeIf { it.isString }?.content     // file frames
    val liveId: String? get() = fileId                                  // live / exchange frames: one voice turn
    val actionId: String? get() = fileId                                // action frames (same shape)
}

/** A conversation he was asked to write down (brain: core/transcripts.py). */
@Serializable
data class TranscriptRow(
    val id: String, val started: String = "", val state: String = "", val minutes: Float = 0f, val people: Int = 0, val about: String = "",
)

@Serializable
data class TranscriptList(val transcripts: List<TranscriptRow> = emptyList())

@Serializable
data class TranscriptLine(val who: String, val at: Float = 0f, val text: String = "")

@Serializable
data class Transcript(
    val id: String, val started: String = "", val minutes: Float = 0f, val people: Int = 0, val summary: String = "",
    val lines: List<TranscriptLine> = emptyList(),
)

/** What the brain has so far, in samples, and whether it heard the user say stop. */
@Serializable
data class TranscriptGot(val size: Long, val stop: Boolean = false)

/** His Spotify sign-in (brain: core/spotify_login.py): how it stands, and Spotify's page to renew it. Empty = he has none to renew. */
@Serializable
data class SpotifyLogin(val about: String = "", val page: String = "", val said: String = "")

/** The Inbox (brain: core/inbox.py). The brain words the cards and picks the buttons; [stamp] goes back with a press,
 *  so nothing happens if the card has changed since it was drawn. */
/** [called]: was his name really said? Only answered when asked (a brain that doesn't know about that leaves it out). */
@Serializable
data class Woke(val kept: Boolean = false, val called: Boolean? = null)

@Serializable
data class InboxState(
    val said: String = "", val items: List<InboxCard> = emptyList(), val switches: List<InboxSwitch> = emptyList(),
    val open: String = "",  // after a press: the live view to go to (ui/LiveActivity.kt)
)

@Serializable
data class InboxCard(
    val id: String, val title: String, val stamp: String, val who: String = "", val about: String = "",
    val theirs: String = "", val his: String = "", val why: String = "", val buttons: List<InboxButton> = emptyList(),
    val sound: Boolean = false,  // there's a recording of the user to play
)

/** [input] set = ask for words first, starting from it; with [chat], in the chat, as a reply to the card. [link] set = open that instead. [app] set = fetch that app from him and install it. */
@Serializable
data class InboxButton(
    @SerialName("do") val action: String, val label: String, val main: Boolean = false,
    val input: String? = null, val hint: String = "", val link: String? = null, val app: String? = null,
    val chat: Boolean = false,
)

@Serializable
data class InboxSwitch(val id: String, val label: String, val on: Boolean, val about: String = "")

@Serializable
data class InboxPress(@SerialName("do") val action: String, val stamp: String, val words: String)

/** What he knows (brain: core/memory_map.py). [undo] = the note just forgotten. */
@Serializable
data class MemoryMap(
    val said: String = "", val undo: Int? = null, val places: List<MemoryPlace> = emptyList(), val notes: List<MemoryNote> = emptyList(),
    val links: List<MemoryLink> = emptyList(), val sheets: List<MemorySheet> = emptyList(),
)

/** One page of the map, laid out by the brain: the top ("" ), or what's inside a group. [up] = the page it was opened from. */
@Serializable
data class MemorySheet(
    val name: String = "", val up: String = "", val width: Float = 1f, val height: Float = 1f,
    val topics: List<MemoryTopic> = emptyList(), val lines: List<MemoryLine> = emptyList(),
)

@Serializable
data class MemoryPlace(val id: String, val label: String, val about: String = "", val movable: Boolean = true)

/** [stamp] goes back with a change, so nothing happens if the note has changed since. [buttons] = what can be done with it, when that isn't the usual. */
@Serializable
data class MemoryNote(
    val id: Int, val stamp: String, val text: String, val place: String, val topics: List<String> = emptyList(),
    val private: Boolean = false, val day: String = "", val buttons: List<MemoryButton>? = null,
)

/** [hint] = ask for some words first, under this. */
@Serializable
data class MemoryButton(@SerialName("do") val action: String, val label: String, val hint: String = "")

@Serializable
data class MemoryLink(val a: Int, val b: Int, val why: String = "")

/** A topic, or a group that [opens] onto its own page. [holds] = every topic in it, or just itself. [group] = its colour. */
@Serializable
data class MemoryTopic(
    val name: String, val x: Float, val y: Float, val r: Float, val group: Int = -1, val notes: Int = 0,
    val opens: Boolean = false, val holds: List<String> = emptyList(),
)

/** Two topics, by where they are in the list. */
@Serializable
data class MemoryLine(val a: Int, val b: Int, val weight: Float = 1f)

@Serializable
data class MemoryAct(@SerialName("do") val action: String, val stamp: String, val value: String)

@Serializable
data class HistMsg(val role: String, val text: String, val source: String? = null, val ts: String? = null, val about: About? = null,
                   val row: Long = 0L, val thread: Long = 0L)

@Serializable
data class ThreadMessages(val messages: List<HistMsg> = emptyList())

/** A chat line in the UI. [imageUri] = a LOCAL file path for an image the user sent (never synced
 *  from the brain); shown as a thumbnail for human context. Serializable because the last ~100
 *  lines are cached locally so the chat isn't blank when the brain/VPN is unreachable.
 *  [pending] = queued in the outbox, not yet delivered; [id] links the line to its outbox entry. */
@Serializable
data class ChatLine(
    val fromCrumpet: Boolean,
    val text: String,
    val source: String? = null,
    val imageUri: String? = null,
    val id: Long = 0L,
    val pending: Boolean = false,
    val fileId: String? = null,   // set on lines carrying a file Crumpet sent (chart/photo/…)
    val fileName: String? = null,
    val mime: String? = null,
    val live: String? = null,     // a voice turn still going on: replaced by its exchange frame
    val at: Long = 0L,            // roughly when, epoch millis (0: not known)
    val about: About? = null,     // the message it replies to, or his answers: [ui.Threads] says when that's worth showing
    val row: Long = 0L,           // the exchange it's part of, by the brain's number...
    val thread: Long = 0L,        // ...and the one its thread began with (0: not in one)
    val more: List<String> = emptyList(),  // the pictures after the first, when several were sent together
) {
    val pictures: List<String> get() = listOfNotNull(imageUri) + more

    /** Can it be replied to? Not one he hasn't had yet, or is still saying. */
    val canReply: Boolean get() = live == null && !pending && (text.isNotBlank() || fileId != null || imageUri != null)

    fun asAbout(): About {
        val start = text.take(ABOUT_CHARS).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        return About(start, !fromCrumpet, if (at > 0) at else id, fileId.orEmpty(), imageUri != null, start.length < text.length)
    }
}

private const val ABOUT_CHARS = 300

/** A user message queued for delivery (persisted outbox — survives restarts and offline gaps). */
@Serializable
data class QueuedMsg(val id: Long, val text: String, val ts: Long, val about: About? = null)

/** A file Crumpet sent us (chart, progress photos, app preview…), fetched from the brain's
 *  GET /file/<id> and stored locally — app-local like [SentImage], since the brain's history
 *  sync doesn't carry files. [ts] (received-at, epoch millis) orders it into rebuilt history. */
@Serializable
data class InboxFile(
    val id: String,
    val name: String,
    val caption: String,
    val mime: String,
    val path: String,
    val ts: Long,
) {
    fun toChatLine() = ChatLine(
        fromCrumpet = true,
        text = caption,
        imageUri = path.takeIf { mime.startsWith("image/") },
        fileId = id,
        fileName = name,
        mime = mime,
        at = ts,
    )
}

/** Record of an image the user sent, kept locally so its thumbnail survives history reloads.
 *  [marker] is exactly the user-text the brain echoes back in history (so we can re-attach), until its [row] is known.
 *  [path] is empty if there were only files, and [shown] is what the chat said then: the brain's own note of it has what was in them. */
@Serializable
data class SentImage(val marker: String, val path: String, val ts: Long, val more: List<String> = emptyList(), val row: Long = 0L, val shown: String? = null) {
    val paths: List<String> get() = listOf(path).filter { it.isNotEmpty() } + more
}

/** Today's health glance for Home/Health screens. */
data class HealthSnapshot(
    val calories: Int? = null,
    val protein: Int? = null,
    val carbs: Int? = null,
    val fat: Int? = null,
    val weightKg: Double? = null,
    val steps: Int? = null,
    val sleepMinutes: Int? = null,
    val recentWorkouts: List<WorkoutLine> = emptyList(),
)

data class WorkoutLine(val title: String, val detail: String, val source: String)

/** A calendar event for the agenda strip / "Up next". */
data class AgendaItem(val title: String, val startMillis: Long, val allDay: Boolean)

// ---- calendar (brain-mediated: GET/POST/DELETE /calendar…; crumpet docs/backlog/calendar.md) ----

/** One server-expanded event instance from GET /calendar, cached locally so the Calendar
 *  screen works offline. Times are the brain's local-naive ISO strings ("2026-07-16T18:00:00",
 *  or "2026-07-16" for all-day) — lexicographic order IS chronological order, all-day first.
 *  Recurring events appear as one row per occurrence sharing a [uid]; [pending] is local-only
 *  (a queued create not yet on the brain). */
@Serializable
data class CalEvent(
    val uid: String,
    val summary: String,
    val start: String? = null,
    val end: String? = null,
    @SerialName("all_day") val allDay: Boolean = false,
    val notes: String = "",
    val recurring: Boolean = false,
    @SerialName("recurrence_id") val recurrenceId: String? = null,
    val pending: Boolean = false,
)

/** The instance's calendar day — every start form begins "YYYY-MM-DD". */
fun CalEvent.day(): java.time.LocalDate? =
    runCatching { java.time.LocalDate.parse(start?.take(10)) }.getOrNull()

/** "HH:MM" for timed events (fixed ISO positions — tolerant of a trailing offset), "" all-day. */
fun CalEvent.timeLabel(): String =
    if (allDay || start == null || start.length < 16 || 'T' !in start) "" else start.substring(11, 16)

/** Epoch millis of the instance start in the system zone (brain times are home-local naive;
 *  a DAVx5-era event may carry an offset — both parse). Null when absent/unparseable. */
fun CalEvent.startMillis(): Long? {
    val s = start ?: return null
    val zone = java.time.ZoneId.systemDefault()
    return runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        .recoverCatching { java.time.LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli() }
        .recoverCatching {
            java.time.LocalDate.parse(s.take(10)).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        .getOrNull()
}

@Serializable
data class CalendarListResponse(val ok: Boolean = false, val days: Int = 0,
                                val events: List<CalEvent> = emptyList())

/** A queued calendar mutation (persisted outbox, same model as the chat outbox).
 *  [kind] = "create" | "delete". The app generates [uid] — the brain saves PUT-by-uid,
 *  so a replayed create overwrites instead of duplicating. [start] uses the brain's
 *  tool format: "YYYY-MM-DD HH:MM", or "YYYY-MM-DD" for all-day. */
@Serializable
data class CalMutation(
    val id: Long,
    val kind: String,
    val uid: String,
    val summary: String = "",
    val start: String = "",
    val end: String = "",
    val allDay: Boolean = false,
    val notes: String = "",
    val repeat: String = "",
    val repeatDays: List<String> = emptyList(),
    val repeatUntil: String = "",
) {
    /** The optimistic row shown (pending) until the brain confirms it into the cache. */
    fun toCalEvent() = CalEvent(
        uid = uid, summary = summary,
        start = if (allDay || " " !in start) start else start.replace(" ", "T") + ":00",
        allDay = allDay, notes = notes, recurring = repeat.isNotBlank() || repeatDays.isNotEmpty(),
        pending = true,
    )
}

/** POST /calendar/busy: [start, end] in UTC, for the next [days]. All of it each time, so what's been moved or dropped goes; 0 days means forget it. */
@Serializable
data class BusyBody(val days: Int, val busy: List<List<String>>)

/** POST /calendar/event body — field names are the brain's endpoint contract. */
@Serializable
data class CalCreateBody(
    val uid: String,
    val summary: String,
    val start: String,
    val end: String = "",
    @SerialName("all_day") val allDay: Boolean = false,
    val notes: String = "",
    val repeat: String = "",
    @SerialName("repeat_days") val repeatDays: List<String> = emptyList(),
    @SerialName("repeat_until") val repeatUntil: String = "",
)
