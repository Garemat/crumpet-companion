package io.github.garemat.crumpet.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/** The hands-free ear: one mic loop that feeds the on-device wake detector
 *  while Crumpet is idle, and on "hey crumpet" chirps, captures the utterance with
 *  silence endpointing, and hands the WAV to [VoiceSession]. Who may keep it running (and
 *  when) is assist/Ear's business; [onStart] fires as each conversation begins, and again if he's called by name during one.
 *  The mic is left alone while he thinks. While he speaks, a conversation listens for the user
 *  talking over him ([TalkOver]); the wake word outside one waits out a short tail first, so his
 *  own voice can't wake him (the satellites' echo guard). */
class HandsFreeLoop(private val context: Context, private val onStart: (wakeWord: Boolean, again: Boolean) -> Unit = { _, _ -> }) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val SILENCE_MEAN_ABS = 0.015f * 32768f  // satellite SILENCE_THRESHOLD
        private const val SILENCE_STOP_MS = 1300L    // quiet this long after speech = done
        private const val ASKED_STOP_MS = 2600L      // the brain says when; this is in case it never does
        private const val SPEECH_WAIT_MS = 6000L     // first utterance: woke but said nothing = stand down
        private const val FOLLOWUP_WAIT_MS = 8000L   // follow-up: silence this long ends the chat (brain's FOLLOWUP_WINDOW)
        private const val UTTERANCE_CAP_MS = 30000L  // people do go on; the brain spots a podcast (core/hearing.py)
        private const val ECHO_TAIL_MS = 1000L       // deaf period after Crumpet's own voice
        private const val INTERJECT_STOP_MS = 900L   // he's been cut off and is waiting, so answer sooner
        private const val ASK_CHUNKS = 70            // 5.6 s: the brain gives up before this, if there is one
        private const val SPEECH_CHUNKS = 2          // one loud chunk is the click of the mic opening
        private const val WORD_CHUNKS = 4            // 320 ms: shorter than this isn't a word
        private const val NAME_BYTES = SAMPLE_RATE * 2 * 55 / 100
        private const val MISSES = 2                 // in a row, before giving up on a conversation
        private const val MAX_TURNS = 12             // matches conversation.MAX_TURNS
        private const val TURN_TIMEOUT_MS = 120000L  // give up waiting on a stuck turn
        private const val DEAD_READS = 125           // 10 s of exact zeros
        private const val SETTLE_MS = 400L           // let audio settle before listening for a follow-up
    }

    private var thread: Thread? = null
    private val talkOver = TalkOver()
    private val clip = WakeClip()
    private val overflow = Overflow()  // on everything read from the microphone, whoever is listening
    private var doubt: Doubt? = null  // was he called at all?
    private var calledAgain = false  // the last capture ended with his name
    private var chirping: MediaPlayer? = null  // held, or it can be cleared away before it's heard
    private var notThem = false  // the last capture was given up: a show, or someone else
    @Volatile private var running = false

    /** True while capturing an utterance after a wake word (the "I'm listening" UI). */
    private val _listening = MutableStateFlow(false)
    val listening = _listening.asStateFlow()

    /** True for the whole back-and-forth, thinking and speaking included. */
    private val _conversing = MutableStateFlow(false)
    val conversing = _conversing.asStateFlow()

    @Volatile private var summoned = false
    @Volatile private var dismissed = false

    /** Start a conversation without the wake word (the assistant button). */
    fun summon() { summoned = true }

    /** Drop the conversation in progress; back to waiting for the wake word. */
    fun dismiss() {
        summoned = false
        dismissed = true
    }

    // If hands-free can't start (mic held by another app, model load failure, missing native
    // lib on this device…) it must NEVER take the face down with it — the loop swallows every
    // throwable, disables itself, and reports the reason here so FaceActivity can surface it
    // instead of the app just vanishing.
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun start() {
        if (running) return
        running = true
        _error.value = null
        thread = Thread(::run, "crumpet-handsfree").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        thread?.join(1500)
        thread = null
        _listening.value = false
    }

    /** Thread entry: the outermost guard. Any failure — model load, native lib, the mic being
     *  unavailable — is caught here, so a broken ear can only ever mean "no hands-free", never
     *  a crash. */
    private fun run() {
        try {
            loop()
        } catch (t: Throwable) {
            Log.e("HandsFree", "wake word loop stopped", t)
            _error.value = t.message?.take(120) ?: t.javaClass.simpleName
            running = false
            _listening.value = false
        }
    }

    @SuppressLint("MissingPermission")  // FaceActivity only starts the loop when granted
    private fun loop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, SAMPLE_RATE),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("microphone unavailable")
        }
        // Music from the phone's own speaker swamps the wake word — cancel our playback
        // out of the capture (covers the converse() follow-ups too: same session).
        val effects = CaptureEffects.attach(record, "ear")
        // Build the detector only after the mic is secured, and tear BOTH down together — a
        // half-built loop (models loaded, mic dead, or vice-versa) must leak neither.
        var detector: WakeWordDetector? = null
        try {
            detector = WakeWordDetector(context)
            val chunk = ShortArray(WakeWordDetector.CHUNK_SAMPLES)
            var mutedUntil = 0L
            var silentReads = 0
            var stale = false
            record.startRecording()
            while (running) {
                // Crucial ordering: check state BEFORE reading. While a turn runs, TtsPlayer
                // holds audio focus and plays the reply; reading the mic in that window could
                // error the AudioRecord and kill the thread — the ear went dead after one wake.
                // So during a turn we don't touch the mic at all.
                if (VoiceSession.state.value != VoiceState.Idle) {
                    mutedUntil = SystemClock.elapsedRealtime() + ECHO_TAIL_MS  // echo tail after
                    detector.reset()
                    stale = true
                    Thread.sleep(60)
                    continue
                }
                if (SystemClock.elapsedRealtime() < mutedUntil) {
                    Thread.sleep(20)  // brief deaf tail so the reply's last words can't re-wake us
                    continue
                }
                if (stale) { reopen(record); stale = false; clip.clear() }
                val n = record.read(chunk, 0, chunk.size)
                if (n < 0) throw IllegalStateException("microphone read error ($n)")  // -> restart
                // A live mic always has some noise. Exact silence means a dead stream, or Android
                // muting us (a call, the mic privacy switch): reopen, and say so if it persists.
                if ((0 until n).any { chunk[it] != 0.toShort() }) silentReads = 0
                else if (++silentReads >= DEAD_READS) throw IllegalStateException("the microphone is muted")
                if (n == chunk.size) clip.add(chunk)  // as it was heard, to be able to see what went wrong
                overflow.clean(chunk, n)
                val woken = n == chunk.size && detector.accept(chunk, overflow.active)
                if (woken) doubt = clip.send(context, detector.score, detector.loud)
                if (woken || summoned) {
                    Log.d("VoiceTiming", if (woken) "wake detected" else "summoned")
                    summoned = false
                    dismissed = false
                    if (!woken) doubt = null
                    if (doubt == null) begin(woken, aloud = true)
                    try {
                        converse(record, chunk, detector)  // the whole back-and-forth, until silence or "no follow up"
                    } finally {
                        doubt = null
                        _conversing.value = false
                    }
                    detector.reset()
                }
            }
        } finally {
            runCatching { record.stop() }
            CaptureEffects.release(effects)
            record.release()
            detector?.close()
            chirping?.release()
            chirping = null
            _listening.value = false
        }
    }

    /** Let on that he's listening. */
    private fun begin(woken: Boolean, aloud: Boolean) {
        _conversing.value = true
        onStart(woken, false)
        if (aloud) chirp()
    }

    /** False once it's known that nobody called him. While that's [Doubt]ful nothing shows; [talking]: no beep over what they're saying. */
    private fun reallyCalled(talking: Boolean): Boolean {
        val said = (doubt ?: return true).settled() ?: return true
        doubt = null
        Log.d("VoiceTiming", if (said) "it was his name" else "nobody called")
        if (said) begin(true, aloud = !talking)
        return said
    }

    /** The mic goes unread for a whole turn, which leaves old audio (Crumpet's own voice) in its
     *  buffer and has been seen to leave the stream dead. Starting it afresh cures both. */
    private fun reopen(record: AudioRecord) {
        record.stop()
        record.startRecording()
    }

    /** One wake word opens a whole conversation (like the desk screens): the first utterance,
     *  then follow-ups with NO wake word, until the user goes quiet for the follow-up window
     *  or the brain's shared policy says they closed it ("no follow up"). Runs on the loop
     *  thread; the mic isn't read during a turn (that's the freeze guard). */
    private fun converse(record: AudioRecord, chunk: ShortArray, detector: WakeWordDetector) {
        var misses = 0
        talkOver.newRoom()
        var called = true
        for (t in 0 until MAX_TURNS) {
            if (!running || dismissed) return
            val speechWait = if (called) SPEECH_WAIT_MS else FOLLOWUP_WAIT_MS
            if (!called) detector.reset()
            val wav = capture(record, chunk, speechWait, called = called, name = detector.takeUnless { called })
            if (wav == null) {
                if (!calledAgain) return  // silence → conversation over
                // They didn't know he was already listening (the phone was locked, say): start over, as they expect.
                Log.d("VoiceTiming", "called by name while listening")
                called = true
                onStart(true, true)
                chirp()
                continue
            }
            called = false
            while (doubt != null) {  // they'd finished before the answer came
                if (!reallyCalled(talking = true)) return
                Thread.sleep(20)
            }
            VoiceSession.sendWav(context, wav)
            // Wait out the thinking WITHOUT touching the mic; once he speaks, listen for being cut off.
            var waitStart = SystemClock.elapsedRealtime()
            while (running && !dismissed && VoiceSession.state.value != VoiceState.Idle &&
                SystemClock.elapsedRealtime() - waitStart < TURN_TIMEOUT_MS
            ) {
                if (VoiceSession.canTalkOver && listenOver(record, chunk, detector)) waitStart = SystemClock.elapsedRealtime()
                else Thread.sleep(50)
            }
            if (!running || dismissed) return
            if (VoiceSession.lastTurnMissed && ++misses < MISSES) { reopen(record); continue }
            if (!VoiceSession.lastTurnMissed) misses = 0
            if (VoiceSession.lastTurnEndedConversation) return  // stop phrase / miss / error
            Thread.sleep(SETTLE_MS)  // let Crumpet's audio tail settle before we listen again
            reopen(record)
        }
    }

    /** Listen while he speaks. True once the user has cut him off (his next answer may already be on its way), false
     *  when he finishes, or the mic won't be read: he's simply not interruptible then. */
    private fun listenOver(record: AudioRecord, chunk: ShortArray, detector: WakeWordDetector): Boolean {
        var asked: EndCheck? = null  // something was heard; he talks on until the brain says it's the user
        try {
            reopen(record)
            detector.reset()
            talkOver.begin()
            val before = ArrayDeque<ShortArray>()  // the start of what they said, from before we were sure
            var skip = 5                           // the click of the mic opening
            while (running && !dismissed && VoiceSession.canTalkOver) {
                val n = record.read(chunk, 0, chunk.size)
                if (n < 0) return waitForSilence()
                overflow.clean(chunk, n)
                if (n < chunk.size || skip-- > 0) continue
                if (detector.accept(chunk, overflow.active)) {
                    Log.d("VoiceTiming", "called by name while speaking")
                    VoiceSession.interrupt()  // the conversation carries on: he's listening again
                    return true
                }
                before.addLast(chunk.copyOf())
                val asking = asked
                if (asking == null) {
                    if (before.size > 6) before.removeFirst()
                    if (!talkOver.hears(level(chunk, n), PcmStreamPlayer.level())) continue
                    Log.d("VoiceTiming", "heard something: asking")
                    asked = EndCheck(context, "&live=1&over=" + VoiceSession.replyId).apply { before.forEach { add(bytes(it)) } }
                    continue
                }
                asking.add(bytes(chunk))
                if (asking.verdict == "stop") {
                    Log.d("VoiceTiming", "told to stop")
                    VoiceSession.interrupt()  // and he's listening
                    return true
                }
                if (!asking.isThem) {
                    if (asking.verdict.isEmpty() && before.size < ASK_CHUNKS) continue
                    asking.close()  // not them, or nobody to ask
                    asked = null
                    while (before.size > 6) before.removeFirst()
                    talkOver.again()
                    continue
                }
                PcmStreamPlayer.pause()
                Log.d("VoiceTiming", "talked over: paused")
                asked = null
                val wav = capture(record, chunk, 0L, before, checking = asking)
                before.clear()
                when (if (wav == null) VoiceSession.Interjection.Nothing else takenIn(wav)) {
                    VoiceSession.Interjection.Cut -> return true
                    VoiceSession.Interjection.OwnVoice -> talkOver.wrong()
                    VoiceSession.Interjection.Nothing -> if (notThem) talkOver.background() else talkOver.begin()
                }
                PcmStreamPlayer.resume()
                Log.d("VoiceTiming", "carrying on")
            }
            return false
        } finally {
            asked?.close()
            VoiceSession.ears = talkOver.summary()
            detector.reset()
        }
    }

    private fun bytes(chunk: ShortArray) = ByteArray(chunk.size * 2) { (chunk[it / 2].toInt() shr (8 * (it % 2))).toByte() }

    private fun waitForSilence(): Boolean {
        Log.w("HandsFree", "can't listen while speaking")
        while (running && !dismissed && VoiceSession.canTalkOver) Thread.sleep(50)
        return false
    }

    private fun takenIn(wav: ByteArray): VoiceSession.Interjection {
        val answer = VoiceSession.interject(context, wav)
        while (!answer.isCompleted) {
            if (!running || dismissed) { answer.cancel(); return VoiceSession.Interjection.Nothing }
            Thread.sleep(20)
        }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        return if (answer.isCancelled) VoiceSession.Interjection.Nothing else answer.getCompleted()
    }

    private fun level(chunk: ShortArray, n: Int): Float {
        var sum = 0L
        for (i in 0 until n) sum += chunk[i].toInt().let { if (it >= 0) it else -it }
        return sum.toFloat() / n / 32768f
    }

    /** Post-wake capture with the satellite path's endpointing: wait for speech up to
     *  [speechWaitMs] (or give up — a false wake / an ended conversation), then stop after a
     *  silence gap, hard-capped. The brain usually says when
     *  they've finished before that ([EndCheck]). Returns WAV, or null when no speech came. With [before], they're
     *  already talking (over him), and this is how it began; [checking] has heard it already. With [name], hearing his
     *  name drops what came before it, which wasn't for him, and sets [calledAgain]. */
    private fun capture(
        record: AudioRecord, chunk: ShortArray, speechWaitMs: Long, before: Collection<ShortArray>? = null,
        called: Boolean = false, checking: EndCheck? = null, name: WakeWordDetector? = null,
    ): ByteArray? {
        _listening.value = doubt == null
        val pcm = ByteArrayOutputStream()
        val started = SystemClock.elapsedRealtime()
        var heardSpeech = before != null
        val stopMs = if (before != null) INTERJECT_STOP_MS else SILENCE_STOP_MS
        var loud = 0
        var loudest = 0        // the most in a row
        var naming = called    // the end of "hey Crumpet" is still in the air
        before?.forEach { c -> c.forEach { pcm.write(it.toInt() and 0xFF); pcm.write((it.toInt() shr 8) and 0xFF) } }
        var silentSince = 0L
        val check = checking ?: EndCheck(context, if (called) "&called=1" else "")
        notThem = false
        calledAgain = false
        var kept = false
        if (checking == null) VoiceSession.hearing("")
        try {
            while (running) {
                if (dismissed || !reallyCalled(heardSpeech)) return null
                if (doubt == null) _listening.value = true
                val now = SystemClock.elapsedRealtime()
                if (now - started > UTTERANCE_CAP_MS) break
                if (!heardSpeech && now - started > speechWaitMs) return null
                val n = record.read(chunk, 0, chunk.size)
                if (n <= 0) break
                overflow.clean(chunk, n)
                if (name != null && n == chunk.size && name.accept(chunk, overflow.active)) { calledAgain = true; return null }
                var sum = 0L
                val piece = ByteArray(n * 2)
                for (i in 0 until n) {
                    val s = chunk[i]
                    piece[2 * i] = s.toByte()
                    piece[2 * i + 1] = (s.toInt() shr 8).toByte()
                    sum += if (s >= 0) s.toLong() else -s.toLong()
                }
                pcm.write(piece)
                check.add(piece)
                if (check.verdict == "done") break
                if (check.verdict == "elsewhere") return null  // even if he was called by name here: two of him heard it
                // A show, or someone else. Whoever just called him by name does get an answer.
                if (check.verdict == "nobody" && !called) { notThem = true; return null }
                val silent = (sum.toFloat() / n) < SILENCE_MEAN_ABS
                if (naming && (silent || pcm.size() > NAME_BYTES)) naming = false
                if (silent) {
                    loud = 0
                    if (heardSpeech) {
                        if (silentSince == 0L) silentSince = now
                        else if (now - silentSince > (if (check.working) ASKED_STOP_MS else stopMs)) {
                            // The brain hears no question and there was next to nothing: his own chime, or a click.
                            if (!called || !check.working || loudest >= WORD_CHUNKS) break
                            heardSpeech = false
                            silentSince = 0L
                        }
                    }
                } else if (!naming) {
                    if (++loud >= SPEECH_CHUNKS) heardSpeech = true
                    loudest = maxOf(loudest, loud)
                    silentSince = 0L
                }
            }
            kept = heardSpeech || check.verdict == "done"
        } finally {
            check.close()
            if (!kept) VoiceSession.hearing("")
            _listening.value = false
        }
        if (!kept) return null
        val bytes = pcm.toByteArray()
        Log.d("VoiceTiming", "captured ${bytes.size / 32}ms speech in " +
            "${SystemClock.elapsedRealtime() - started}ms of listening")
        return pcmToWav(bytes)
    }

    private fun chirp() {
        runCatching {
            val fd = context.assets.openFd("oww/awake.wav")
            chirping?.release()
            chirping = MediaPlayer().apply {
                setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                fd.close()
                prepare()
                start()
            }
        }
    }
}
