package io.github.garemat.crumpet.net

import io.github.garemat.crumpet.audio.Saying
import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.data.ThreadMessages
import io.github.garemat.crumpet.data.AttachResult
import io.github.garemat.crumpet.data.BusyBody
import io.github.garemat.crumpet.data.CalCreateBody
import io.github.garemat.crumpet.data.CalendarListResponse
import io.github.garemat.crumpet.data.HealthRecord
import io.github.garemat.crumpet.data.InFrame
import io.github.garemat.crumpet.data.InboxButton
import io.github.garemat.crumpet.data.InboxCard
import io.github.garemat.crumpet.data.InboxPress
import io.github.garemat.crumpet.data.InboxState
import io.github.garemat.crumpet.data.SpotifyLogin
import io.github.garemat.crumpet.data.MemoryAct
import io.github.garemat.crumpet.data.MemoryMap
import io.github.garemat.crumpet.data.Transcript
import io.github.garemat.crumpet.data.TranscriptGot
import io.github.garemat.crumpet.data.TranscriptList
import io.github.garemat.crumpet.data.TranscriptRow
import io.github.garemat.crumpet.data.IngestBatch
import io.github.garemat.crumpet.data.IngestResult
import io.github.garemat.crumpet.data.OutMessage
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.data.PresenceBatch
import io.github.garemat.crumpet.data.PresenceResult
import io.github.garemat.crumpet.data.EarResult
import io.github.garemat.crumpet.data.VoiceResult
import io.github.garemat.crumpet.data.Woke
import io.github.garemat.crumpet.geo.PresenceEvent
import io.github.garemat.crumpet.ui.Upload
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.forms.ChannelProvider
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/** Single place all brain I/O goes through: the ingest POST + the live chat/push WS. */
object Net {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val client: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine {
                // Client-side WS pings: without these a dead tunnel is a ZOMBIE — the socket
                // looks connected forever, nothing arrives, and only an app restart recovers
                // (seen 2026-07-03: a reply finished mid-build and never landed). OkHttp kills
                // the connection when a ping goes unanswered → onClose → the reconnect loop
                // takes over and the history sync delivers whatever we missed.
                config { pingInterval(java.time.Duration.ofSeconds(20)) }
            }
            install(ContentNegotiation) { json(json) }
            install(WebSockets)
            // Per-request timeouts are set where needed; this just enables the plugin.
            install(HttpTimeout)
        }
    }

    // ---- health ingest ----
    suspend fun ingest(base: String, token: String, records: List<HealthRecord>): IngestResult {
        if (base.isBlank() || records.isEmpty()) return IngestResult(true)
        return client.post("$base/health/ingest") {
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(IngestBatch(records))
        }.body()
    }

    // ---- presence (coarse geofence labels; crumpet docs/backlog/presence.md) ----
    /** Ship queued presence events. Throws on any failure so the caller's outbox holds. */
    suspend fun presencePost(base: String, token: String, events: List<PresenceEvent>): PresenceResult {
        if (base.isBlank() || events.isEmpty()) return PresenceResult(true)
        val resp = client.post("$base/presence") {
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(PresenceBatch(events))
        }
        if (resp.status.value != 200) throw IllegalStateException("presence post ${resp.status.value}")
        return resp.body()
    }

    /** The answer to a "notifications" or "messages" action, for the brain that asked. */
    suspend fun postNotifications(base: String, token: String, id: String, answer: io.github.garemat.crumpet.notify.NotificationAnswer) =
        postAnswer(base, token, id, answer)

    suspend fun postMessages(base: String, token: String, id: String, answer: io.github.garemat.crumpet.notify.MessagesAnswer) =
        postAnswer(base, token, id, answer)

    suspend fun postContacts(base: String, token: String, id: String, answer: io.github.garemat.crumpet.push.ContactsAnswer) =
        postAnswer(base, token, id, answer)

    suspend fun postChats(base: String, token: String, id: String, answer: io.github.garemat.crumpet.notify.ChatsAnswer) =
        postAnswer(base, token, id, answer)

    private suspend inline fun <reified T> postAnswer(base: String, token: String, id: String, answer: T) {
        client.post("$base/notifications/$id?v=2") {
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(answer)
        }
    }

    // ---- calendar (brain-mediated CalDAV; crumpet docs/backlog/calendar.md phase 2) ----
    // The write calls speak the brain's outbox contract: 200 → done, 400 → the brain
    // PERMANENTLY rejected it (return the reason; the caller drops the mutation), anything
    // else (offline, 502 Radicale down, 503 unconfigured) → throw, the sync retries later.

    suspend fun calendarList(base: String, token: String, days: Int): CalendarListResponse {
        val resp = client.get("$base/calendar?days=$days") { header("X-Crumpet-Token", token) }
        if (resp.status.value != 200) throw IllegalStateException("calendar read ${resp.status.value}")
        return resp.body()
    }

    /** Returns null on success, the brain's reason when permanently rejected, throws when retryable. */
    suspend fun calendarCreate(base: String, token: String, body: CalCreateBody): String? {
        val resp = client.post("$base/calendar/event") {
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return when (resp.status.value) {
            200 -> null
            400 -> resp.bodyAsText().take(200).ifBlank { "the brain refused it" }
            else -> throw IllegalStateException("calendar write ${resp.status.value}")
        }
    }

    /** Same contract as [calendarCreate]; deleting an already-gone uid is a 200 on the brain. */
    suspend fun calendarDelete(base: String, token: String, uid: String): String? {
        val resp = client.delete("$base/calendar/event/$uid") { header("X-Crumpet-Token", token) }
        return when (resp.status.value) {
            200 -> null
            400 -> resp.bodyAsText().take(200).ifBlank { "the brain refused it" }
            else -> throw IllegalStateException("calendar delete ${resp.status.value}")
        }
    }

    /** When the user is busy at work: the times only (sync/WorkCalendar). */
    suspend fun busy(base: String, token: String, body: BusyBody) {
        val resp = client.post("$base/calendar/busy") {
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        check(resp.status.value == 200) { "busy times ${resp.status.value}" }
    }

    // ---- transcripts ----
    suspend fun transcripts(base: String, token: String): List<TranscriptRow> =
        client.get("$base/transcripts") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } }
            .also { check(it.status.value == 200) }.body<TranscriptList>().transcripts

    suspend fun transcript(base: String, token: String, id: String): Transcript =
        client.get("$base/transcripts/$id") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } }
            .also { check(it.status.value == 200) }.body()

    suspend fun transcriptStart(base: String, token: String): String =
        client.post("$base/transcripts") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 10_000 } }
            .also { check(it.status.value == 200) }.body<Map<String, String>>().getValue("id")

    /** The next piece, [at] samples in. Null = he has finished with this one. */
    suspend fun transcriptSound(base: String, token: String, id: String, at: Long, pcm: ByteArray): TranscriptGot? {
        val resp = client.post("$base/transcripts/$id/sound?at=$at") {
            timeout { requestTimeoutMillis = 60_000; socketTimeoutMillis = 60_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.OctetStream)
            setBody(pcm)
        }
        if (resp.status.value == 410) return null
        check(resp.status.value == 200)
        return resp.body()
    }

    /** end, delete or rename. False = there's no such transcript. */
    suspend fun transcriptAct(base: String, token: String, id: String, what: String, old: String = "", new: String = ""): Boolean {
        val resp = client.post("$base/transcripts/$id/$what") {
            timeout { requestTimeoutMillis = 15_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(mapOf("old" to old, "new" to new))
        }
        check(resp.status.value == 200 || resp.status.value == 404)
        return resp.status.value == 200
    }

    // ---- the Inbox ----
    suspend fun inbox(base: String, token: String): InboxState =
        inboxAnswer(client.get("$base/admin/inbox") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } })

    suspend fun inboxPress(base: String, token: String, card: InboxCard, button: InboxButton, words: String): InboxState =
        inboxAnswer(client.post("$base/admin/inbox/${card.id}") {
            // He may be writing a draft, which takes a model up to a minute, or sending an email.
            timeout { requestTimeoutMillis = 100_000; socketTimeoutMillis = 100_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(InboxPress(button.action, card.stamp, words))
        })

    /** The recording a card asks about ([InboxCard.sound]), as a WAV. */
    suspend fun inboxSound(base: String, token: String, card: String): ByteArray =
        client.get("$base/admin/inbox/$card/sound") {
            timeout { requestTimeoutMillis = 20_000 }
            header("X-Crumpet-Token", token)
        }.also { check(it.status.value == 200) }.body()

    suspend fun inboxSwitch(base: String, token: String, id: String, on: Boolean): InboxState =
        inboxAnswer(client.post("$base/admin/switch/$id") {
            timeout { requestTimeoutMillis = 15_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(mapOf("on" to on))
        })

    /** 409 = the card had changed and nothing was done; it carries the list as it is now, like a 200. */
    private suspend fun inboxAnswer(resp: HttpResponse): InboxState {
        if (resp.status.value != 200 && resp.status.value != 409) throw IllegalStateException("inbox ${resp.status.value}")
        return resp.body()
    }

    // ---- his Spotify sign-in ----
    suspend fun spotify(base: String, token: String): SpotifyLogin {
        val resp = client.get("$base/admin/spotify") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } }
        check(resp.status.value == 200) { "spotify ${resp.status.value}" }
        return resp.body()
    }

    /** What the page gave back. True = signed in; either way, his words for it. */
    suspend fun spotifyAnswer(base: String, token: String, code: String, state: String): Pair<Boolean, String> {
        val resp = client.post("$base/admin/spotify") {
            timeout { requestTimeoutMillis = 25_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(mapOf("code" to code, "state" to state))
        }
        check(resp.status.value == 200 || resp.status.value == 422) { "spotify ${resp.status.value}" }
        return (resp.status.value == 200) to resp.body<SpotifyLogin>().said
    }

    // ---- what he knows ----
    suspend fun memory(base: String, token: String): MemoryMap =
        memoryAnswer(client.get("$base/admin/memory") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } })

    suspend fun memoryAct(base: String, token: String, note: Int, act: MemoryAct): MemoryMap =
        memoryAnswer(client.post("$base/admin/memory/$note") {
            timeout { requestTimeoutMillis = 15_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.Json)
            setBody(act)
        })

    /** 409 = the note had changed, 422 = he said no. Nothing was done, and they carry the map as it is now. */
    private suspend fun memoryAnswer(resp: HttpResponse): MemoryMap {
        check(resp.status.value in listOf(200, 409, 422)) { "memory ${resp.status.value}" }
        return resp.body()
    }

    suspend fun thread(base: String, token: String, first: Long): List<HistMsg> {
        val resp = client.get("$base/thread/$first") { header("X-Crumpet-Token", token); timeout { requestTimeoutMillis = 15_000 } }
        check(resp.status.value == 200) { "thread ${resp.status.value}" }
        return resp.body<ThreadMessages>().messages
    }

    // ---- attachment (photo / PDF / doc) → /attach ----
    suspend fun attach(
        base: String, token: String, text: String,
        files: List<Upload>, about: About? = null,
    ): AttachResult {
        if (base.isBlank()) return AttachResult(false, "Not paired.")
        return client.post("$base/attach") {
            // Vision can swap the model in + infer — give it room (default read timeout is ~10s).
            // Game mode stretches this further: every model load is cold + partial-CPU, and a
            // turn can queue behind another (e.g. a PDF ingest), so 3 minutes wasn't enough.
            timeout {
                requestTimeoutMillis = 300_000
                socketTimeoutMillis = 300_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        if (text.isNotBlank()) append("text", text)
                        if (about != null) append("about", json.encodeToString(about))
                        for (f in files) append(
                            "file", ChannelProvider(f.file.length()) { f.file.readChannel() },  // read as it's sent: a few big ones don't fit in memory
                            Headers.build {
                                append(HttpHeaders.ContentType, f.mime.ifBlank { "application/octet-stream" })
                                append(HttpHeaders.ContentDisposition, "filename=\"${f.name.replace(Regex("[\"\\r\\n]"), "'")}\"")
                            },
                        )
                    },
                ),
            )
        }.body()
    }

    // ---- voice turn (PTT WAV) → /voice; reply audio ← /tts/<id> ----
    /** [interject] = the reply (its tts id) this was said over the top of. Then "not ok" means carry on with it, and an
     *  ok without a tts id means just be quiet. [ears] is a line for the brain's log on how listening went.
     *  [stream]=true asks the brain for the sentence-streamed contract (?stream=pcm):
     *  the response returns right after STT and the tts id plays live via streamTts.
     *  An old brain ignores the query and answers the blocking WAV shape — VoiceResult
     *  tells them apart, so the caller degrades transparently. */
    suspend fun voice(base: String, token: String, wav: ByteArray, stream: Boolean = false,
                      screen: String = "", screenDetail: String = "", interject: String = "", ears: String = "",
                      locked: Boolean = false, sure: Boolean = false, car: Boolean = false, about: About? = null): VoiceResult {
        if (base.isBlank()) return VoiceResult(false, error = "Not paired.")
        val url = if (stream) "$base/voice?stream=pcm" + (if (screen.isEmpty()) "" else "&screen=$screen") +
            (if (interject.isEmpty()) "" else "&interject=$interject") + (if (sure) "&sure=1" else "") + (if (locked) "&locked=1" else "") + (if (car) "&car=1" else "") + "&can=transcribe" else "$base/voice"
        return client.post(url) {
            // STT + a full brain turn + TTS — same generous window as /attach.
            timeout {
                requestTimeoutMillis = 300_000
                socketTimeoutMillis = 300_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
            if (ears.isNotEmpty()) header("X-Crumpet-Ears", ears)
            if (screenDetail.isNotEmpty()) header("X-Crumpet-Screen", screenDetail)
            if (about != null) header("X-Crumpet-About", java.net.URLEncoder.encode(json.encodeToString(about), "UTF-8").replace("+", "%20"))
            contentType(ContentType("audio", "wav"))
            setBody(wav)
        }.body()
    }

    /** The next piece of what the mic is hearing ([at] samples came before it): has the user finished? [how]: "&over=1", they're talking over him; "&called=1", they've just said his name; "&live=1&over=<reply>", is it them, while he talks on? */
    suspend fun ear(base: String, token: String, id: String, at: Int, pcm: ByteArray, how: String): EarResult =
        client.post("$base/voice/ear/$id?at=$at$how") {
            timeout { requestTimeoutMillis = 1500; socketTimeoutMillis = 1500; connectTimeoutMillis = 1500 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.OctetStream)
            setBody(pcm)
        }.also { check(it.status.value == 200) }.body()

    /** The few seconds that woke him, so the brain can work out what sets him off by mistake. It stays on the user's PC. */
    suspend fun woke(base: String, token: String, pcm: ByteArray, how: String): Woke {
        return client.post("$base/voice/woke?$how") {
            timeout { requestTimeoutMillis = 10_000; socketTimeoutMillis = 10_000; connectTimeoutMillis = 5_000 }
            header("X-Crumpet-Token", token)
            contentType(ContentType.Application.OctetStream)
            setBody(pcm)
        }.also { check(it.status.value == 200) }.body()
    }

    /** The phone is unlocked now ([VoiceResult.needUnlock]); answers like [voice]. */
    suspend fun voiceUnlocked(base: String, token: String, id: String): VoiceResult =
        client.post("$base/voice/unlocked/$id") { header("X-Crumpet-Token", token) }.also { check(it.status.value == 200) }.body()

    /** The screenshot a voice turn asked for ([VoiceResult.needScreen]); answers like [voice]. */
    suspend fun voiceScreen(base: String, token: String, id: String, jpeg: ByteArray): VoiceResult =
        client.post("$base/voice/screen/$id") {
            timeout {
                requestTimeoutMillis = 60_000
                socketTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
            contentType(ContentType("image", "jpeg"))
            setBody(jpeg)
        }.body()

    /** The synthesized reply is ephemeral on the brain (5-min TTL) — fetch it promptly. */
    suspend fun fetchTts(base: String, token: String, id: String): ByteArray =
        client.get("$base/tts/$id") {
            timeout {
                requestTimeoutMillis = 60_000
                socketTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
        }.body()

    /** Play a sentence-streamed reply as it synthesizes: GET /tts/<id> on a ?stream=pcm
     *  turn is chunked raw PCM16 mono whose bytes arrive WHILE the brain generates.
     *  [onRate] fires once with the sample rate (header, sent with the first sentence);
     *  [onChunk] gets each buffer as it lands. Returns when the brain finishes the reply.
     *  The response headers can take as long as the turn's first sentence (minutes if a
     *  game holds the GPU and the brain degrades to whole-reply synthesis), so the
     *  request window matches /voice; the socket window only bounds mid-reply stalls. */
    suspend fun streamTts(
        base: String,
        token: String,
        id: String,
        onOver: () -> Unit = {},  // he did it without a word: the conversation is finished
        onRate: suspend (Int) -> Unit,
        onChunk: suspend (ByteArray, Int) -> Unit,
    ) {
        client.prepareGet("$base/tts/$id") {
            timeout {
                requestTimeoutMillis = 300_000
                socketTimeoutMillis = 120_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
        }.execute { resp ->
            if (resp.headers["X-Over"] == "1") onOver()
            onRate(resp.headers["X-Sample-Rate"]?.toIntOrNull() ?: 24_000)
            val channel = resp.bodyAsChannel()
            val buf = ByteArray(16_384)
            // 16-bit alignment: network reads land on arbitrary byte boundaries, and
            // handing an ODD length to AudioTrack splits a sample — every sample after
            // it is byte-shifted garbage (LOUD static) until another odd read
            // rebalances. Carry the odd tail byte into the next chunk instead.
            var carry = -1
            while (true) {
                var off = 0
                if (carry >= 0) {
                    buf[0] = carry.toByte()
                    off = 1
                    carry = -1
                }
                val n = channel.readAvailable(buf, off, buf.size - off)
                if (n == -1) {
                    break  // a dangling half-sample at EOF is dropped by design
                }
                var len = off + n
                if (len % 2 != 0) {
                    // `and 0xFF`: Byte.toInt() sign-extends, and a carried byte >= 0x80
                    // would read as negative — colliding with the -1 "no carry" sentinel
                    // and getting DROPPED, which flips the alignment permanently (the
                    // "static got worse" report, 2026-07-16). Keep carry in 0..255.
                    carry = buf[len - 1].toInt() and 0xFF
                    len -= 1
                }
                if (len > 0) onChunk(buf, len)
            }
        }
    }

    // ---- files Crumpet offers (a {"type":"file"} frame carries the id; this gets the bytes) ----
    suspend fun fetchFile(base: String, token: String, id: String): ByteArray =
        client.get("$base/file/$id") {
            timeout {
                requestTimeoutMillis = 120_000
                socketTimeoutMillis = 120_000
                connectTimeoutMillis = 30_000
            }
            header("X-Crumpet-Token", token)
        }.body()

    // ---- live chat / push connection (held open by PresenceService) ----
    private val _frames = MutableSharedFlow<InFrame>(extraBufferCapacity = 64)
    val frames = _frames.asSharedFlow()
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private val _status = MutableStateFlow("Not connected")
    val status: StateFlow<String> = _status     // human-readable, surfaced in Setup for feedback

    // User messages ride the PERSISTED outbox (Prefs) so they survive restarts and offline gaps;
    // the WS session sends it in order, and an entry goes only when the brain says `received`: a dead
    // tunnel takes a send without an error. Control frames (ack/read) stay volatile — the brain re-flushes
    // undelivered pushes on reconnect anyway, so losing one costs nothing.
    private val control = Channel<String>(Channel.BUFFERED)
    private val queued = Channel<Unit>(Channel.CONFLATED)    // "outbox has new content" signal
    private val retryKick = Channel<Unit>(Channel.CONFLATED) // "network is back — retry now" signal

    /** Signal that the caller just persisted a new outbox entry (persist FIRST, then call this). */
    fun notifyQueued() { queued.trySend(Unit) }

    /** Collapse the reconnect backoff — called when Android reports connectivity returned. */
    fun retryNow() { retryKick.trySend(Unit) }

    /** Tell the brain this device received a proactive push (stop redelivering it).
     *  Non-blocking: if offline the brain re-flushes pending on reconnect anyway. */
    fun ack(id: Int) { control.trySend("""{"type":"ack","id":$id}""") }

    /** Tell the brain the user has seen a proactive push (dismiss it on other devices). */
    fun read(id: Int) { control.trySend("""{"type":"read","id":$id}""") }

    /** Confirm (or refuse) a device action the brain fired — it's waiting on this to tell
     *  the user "on it" vs "your phone didn't pick that up". */
    fun ackAction(id: String, ok: Boolean, onceUnlocked: Boolean = false) {
        val waiting = if (onceUnlocked) ""","waiting":"unlock"""" else ""
        control.trySend("""{"type":"action_ack","id":"$id","ok":$ok$waiting}""")
    }

    /** An alarm was turned off, or back on, here (alarm/AlarmStore). */
    fun alarm(key: String, on: Boolean) {
        control.trySend("""{"type":"alarm","key":"$key","on":$on}""")
    }

    /** alarm/RingNews. [at] lets the brain tell news from something that has long stopped. */
    fun ringing(on: Boolean, at: Long, label: String) {
        control.trySend(buildJsonObject { put("type", "ringing"); put("on", on); put("at", at); put("label", label) }.toString())
    }

    /** push/ScreenWatch. Not worth keeping for later: it's told again on connecting. */
    fun phone(on: Boolean, at: Long, up: Long, next: Long, mine: Boolean) {
        if (_connected.value) control.trySend("""{"type":"phone","on":$on,"at":$at,"up":$up,"next":$next,"mine":$mine}""")
    }

    // Full-screen/car mode parks the brain's workshop while it holds (car-mode.md). The flag
    // is remembered so a RECONNECT re-asserts it — the brain scopes it to the socket's life,
    // so a drop while the face is up would otherwise silently un-park the workshop.
    @Volatile private var engagedNow = false

    fun engaged(active: Boolean) {
        engagedNow = active
        control.trySend("""{"type":"engaged","active":$active}""")
    }

    /** [sent]: what has gone over THIS connection. The rest of the outbox is sent (again): the brain ignores an id it has had. */
    private suspend fun DefaultClientWebSocketSession.drainOutbox(prefs: Prefs, sent: MutableSet<Long>) {
        for (m in prefs.outbox()) if (sent.add(m.id)) send(Frame.Text(json.encodeToString(OutMessage(id = m.id, text = m.text, about = m.about))))
    }

    /** He has it. The words go along with the frame, for a chat that isn't showing them yet. */
    private suspend fun arrived(frame: InFrame, prefs: Prefs): InFrame {
        val id = frame.sentId ?: return frame
        val message = prefs.outbox().firstOrNull { it.id == id }
        prefs.removeFromOutbox(id)
        return frame.copy(text = message?.text, about = message?.about)
    }

    /** Maintain the WS with reconnect-on-drop until the calling scope is cancelled.
     *  Backoff doubles 4s → 5min while unreachable (an off-VPN phone shouldn't burn battery
     *  hammering every 4s) and resets on success; retryNow() short-circuits the wait. */
    suspend fun maintain(base: String, token: String, prefs: Prefs) {
        if (base.isBlank() || token.isBlank()) {
            _status.value = "Enter the brain URL + token first"
            return
        }
        val wsUrl = base.replaceFirst("http", "ws") + "/chat?token=" + token
        var backoff = 4_000L
        while (coroutineContext.isActive) {
            _status.value = "Connecting…"
            try {
                client.webSocket(wsUrl) {
                    _connected.value = true
                    _status.value = "Connected over WireGuard"
                    backoff = 4_000L
                    val sender = launch {
                        if (engagedNow) send(Frame.Text("""{"type":"engaged","active":true}"""))
                        val sent = mutableSetOf<Long>()
                        drainOutbox(prefs, sent)  // deliver anything queued while offline, in order
                        while (isActive) {
                            select<Unit> {
                                control.onReceive { send(Frame.Text(it)) }
                                queued.onReceive { drainOutbox(prefs, sent) }
                            }
                        }
                    }
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                runCatching { json.decodeFromString<InFrame>(frame.readText()) }
                                    .getOrNull()?.let {
                                        if (it.type == "live") it.liveId?.let { id -> it.saying?.let { s -> Saying.add(id, s, it.at) } }
                                        _frames.emit(if (it.type == "received") arrived(it, prefs) else it)
                                    }
                            }
                        }
                    } finally {
                        sender.cancel()
                    }
                }
            } catch (e: Exception) {
                _status.value = "Can't reach Crumpet — " + (e.message?.take(60) ?: "check the URL/VPN")
            }
            _connected.value = false
            if (coroutineContext.isActive) {
                withTimeoutOrNull(backoff) { retryKick.receive() }
                backoff = min(backoff * 2, 300_000L)
            }
        }
    }
}
