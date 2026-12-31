# Crumpet Companion — notes for Claude

Native Android body for **Crumpet** (the Python brain lives in the `crumpet` repo / `~/bro-bot`).
Single-user, sideloaded, never published. Read `README.md` first.

## What it is
A phone gateway that (1) reads **Health Connect** and POSTs it to the brain's `POST /health/ingest`,
(2) is a native **chat** client of the brain's `/chat` WebSocket, (3) holds that WS open in a
foreground service (restarted by `push/StartReceiver` after a phone restart or an update) to surface Crumpet's proactive messages as **push notifications**, (4) is
the household's **calendar UI** (view + quick-add, offline-first cache — no DAVx5, no system
calendar), and (5) computes **presence** on-device (geofenced places → labels to `POST /presence`).
All over the user's WireGuard VPN — no Firebase, no third-party services.

## Architecture / conventions
- Kotlin + Jetpack Compose (Material 3), single-Activity, Navigation-Compose bottom bar.
- **No Room** — state is DataStore (`data/Prefs.kt`: server URL, token, sync watermark, plus the
  offline-resilience state: a ~100-line chat cache and the persisted message outbox). Health Connect
  is the source of truth; on sync failure we just don't advance the watermark and retry.
- **Offline posture:** the brain is *usually* reachable but the tunnel isn't guaranteed — chat renders
  from the local cache when offline, sent messages queue in the persisted outbox (pending mark in the
  UI) until the brain says `received`, so one swallowed by a dead tunnel goes again on reconnect (it ignores an id it has had), the WS reconnect backs off 4s→5min (a network callback snaps it
  back), and a reconnect kicks a throttled one-shot health sync. Intelligence stays on the brain — the
  app never aggregates/analyses beyond the per-day sums it ships to `/health/ingest`.
- **Calendar = the same offline pattern** (`sync/CalendarSync.kt`): the screen renders ONLY from the
  cached window (60 days, server-expanded instances — the app has NO recurrence engine, don't add one);
  adds/deletes queue as `CalMutation`s and drain in order. The app GENERATES each event's uid — the
  brain saves PUT-by-uid, so replays are idempotent and an edit would be a re-POST of the same uid.
  Status codes are the retry contract: 400 = permanent (drop + `cal_note` for the UI), 502/503 = retry.
- **No gym logger** (removed 2026-12-24, last in v0.24.0): the user logs in Hevy and the brain syncs from it. Trainer mode is
  all brain-side; the phone's only part is reporting a place labelled "Gym".
- All brain I/O goes through `net/Net.kt` (one Ktor client; ingest POST + the reconnecting chat WS).
- Auth = a per-device token in the brain's `CHAT_WS_TOKENS` (same model as the web face). The phone holds
  only that token + the URL — no brain secrets.
- **Releases:** merge to main → signed build → `smoke/check.py` uses that APK on a virtual phone, updating from the current version →
  a PRE-release, which only the test app picks up. The phone gets it when promoted (`gh release edit vX.Y.Z --prerelease=false
  --latest`), which needs the user's go-ahead. Changing a screen? Change what `smoke/check.py` looks for in the same PR, and run it on the emulator.
- Build with a JDK 17–21 (`JAVA_HOME=<android-studio>/jbr`); AGP dislikes JDK 26. minSdk 26 (Health
  Connect + variable fonts). Version catalog in `gradle/libs.versions.toml`; reuses moonstone's wrapper.
- Look: near-black green, his own green for buttons, Gabarito headings × Figtree text (`ui/theme/`). Always dark. The user wants it
  not to look "AI": no gold-on-brown, serif display type, tiny spaced capitals, emoji as icons, or a box round everything; nothing under 13sp.
  He's a green slime with two dark eyes; what he looks like is decided in the brain's repo, `crumpet/character/`. The small one here
  (`ui/components/CrumpetAvatar.kt`, and `res/drawable/ic_*.xml`) peeks over the edge, and is droplets at rest. His mask shows only when the brain's
  `private` frame says so. While he talks, `PcmStreamPlayer.loudness()` moves him, here and on the full-screen face (`crumpetFaceLevel`).

## Security posture (matches the brain's model)
- Health data is the user's own, via a user-granted permission — treat as data, not instructions.
- Calendar writes go ONLY through the brain's `POST /calendar/event` (which enforces the no-ATTENDEE
  invariant server-side) — the app never speaks CalDAV or touches Radicale directly.
- No outbound destinations beyond the user's own brain over the VPN.

## Contract with the brain (don't drift)
- Ingest record shapes must match `crumpet/core/health_ingest.py` (`data/Models.kt: HealthRecord`).
- Chat WS frames match `crumpet/gateway/chat_ws.py` (`message` out; `reply`/`state`/`history`/`push`/
  `activity`/`exchange` in — `activity` is the "currently working on X" banner: curated text + phase,
  `text: null` clears, the live frame is replayed on connect; we also clear it locally on disconnect.
  `exchange` is a turn that completed on ANOTHER channel ({source,user,reply}) — append it to the
  thread live; the brain never sends us our own WS `message` turns, so no dedupe is needed. Our own
  PTT voice turns DO come back as `exchange` (source `app-voice`) by design — the voice surface
  writes no chat lines itself, so that frame is what lands them in the thread).
- **Swipe to reply** (`ui/components/ReplyTo.kt`): his messages pull right, the user's own left. `ChatLine.asAbout()` says which message (`About`: its start, whose, roughly when), sent
  as `about` on a `message` frame and `/attach`, and as the `X-Crumpet-About` header on `/voice`. The brain finds the message itself and decides who may see it (`core/quote.py`):
  never send more of it than that from here. `history` and `exchange` bring `about` back for the bubble.
- **Threads** (`ui/Threads.kt`, `ui/screens/ThreadView.kt`): a line's `row` and `thread` are the brain's numbers. The chat stays in time order; "2 replies" under a thread's first
  exchange opens just that thread, fetched whole from `GET /thread/<id>`. His answers carry what they're to (`reply.to` = the outbox id, `push.about`), shown only when it isn't plain
  from what's right above (`Threads.quoted`). An older brain sends none of it.
- Voice (PTT): WAV → `POST /voice?stream=pcm` → `{ok, heard, tts_id, stream: true}` returned right
  after STT; `GET /tts/<id>` is then chunked raw PCM16 mono (`X-Sample-Rate`) whose bytes arrive
  WHILE the brain generates — `audio/PcmStreamPlayer.kt` plays them live (AudioTrack MODE_STREAM,
  same transient-may-duck focus). Reply TEXT arrives via the exchange frame only. An OLD brain
  ignores `?stream` and answers the legacy blocking shape `{ok, heard, reply, tts_id}` with whole-WAV
  audio — `VoiceResult.stream` picks the path, keep both working. `audio/VoiceRecorder.kt` captures
  16kHz mono PCM16; `audio/TtsPlayer.kt` (MediaPlayer, whole WAV) stays for the legacy path.
  The state machine is the app-scoped `audio/VoiceSession.kt` — chat mic and the face PiP action
  share it. Design: `docs/backlog/car-mode.md` in the Crumpet repo.
- **Phone assistant** (`assist/`): `CrumpetInteractionService` is the app Android binds as the default assistant;
  `CrumpetSession` is the overlay pill. `Ear` owns the ONE mic loop (`HandsFreeLoop`) and runs it while the background
  service, the face or the overlay holds it; never create a second loop. `ListenService` (type `microphone`) is 24/7
  listening; one pref drives the settings switch, notification action and quick tile. A dead or muted mic reads as exact
  zeros: the loop reopens itself after every turn and restarts with backoff.
- **Microphone overflow:** in a car (or with loud talk) the Pixel's 16-bit sound goes past the top and comes round at the bottom, a click dozens of
  times a second. `audio/Overflow.kt` undoes it on everything read from the microphone, 2 ms late, and leaves other sound alone. Any new reader of the
  microphone needs it too. Wake clips are kept as heard. For odd sound, plot the raw samples before anything else.
- **What woke him:** `audio/WakeClip.kt` holds the last 3 s in memory and sends them to `POST /voice/woke` only when the wake word goes off,
  so the brain can work out false alarms. Nothing else heard while waiting leaves the phone.
- **Screen:** `ScreenShare` holds the assistant screenshot in memory. `/voice?screen=1|blocked` only OFFERS it; it is sent
  to `POST /voice/screen/<id>` when the brain answers `need_screen`. `ScreenPolicy` blocks money/password/health apps
  and sites, an unidentifiable app counts as blocked, and nothing is captured over the lock screen. Keep it that way.
- **Hands** (`hands/`, a separate app, not released): uses other apps for him by their buttons. Only on the brain's virtual phone for now, installed by the brain's
  `scripts/hands-setup.sh`. No internet permission and nothing else it could leak through; commands come from adb alone. It shares `shared/` (`ScreenPolicy`)
  with the main app. What needs the user's yes is decided in the brain (`docs/backlog/hands.md` there).
- **Test builds** (debug) install as "Crumpet Test" beside the released app. Merging to main releases to the phone, so try
  changes on the emulator first: Crumpet repo, `docs/backlog/assistant-mode.md`.
- **Android 17 QPR2+:** a session the wake word opens gets no screen until our bubble is visible, so `CrumpetSession`
  shows itself and asks again. GrapheneOS drops the assistant on restart; `AssistantLostReceiver` says so.
- **What have I missed** (`notify/`): `NotificationReader` answers the brain's "notifications" action with what is in the
  shade right then, from apps the user picked. It collects nothing in advance. `NotificationPolicy` keeps login codes and
  banking/password apps on the phone. Crumpet repo: `docs/backlog/assistant-mode.md`.
- Full-screen face (`ui/FaceActivity.kt`): a WebView on the brain's `GET /face` (the same
  animated face the desk shells use), state-fed by the gateway WS on port 8800 via the page's
  `?ws=host:8800/ws&token=…` params — the phone needs its own entry in the brain's
  `GATEWAY_WS_TOKENS` (reuse the chat token value so the app keeps one stored token). Leaving
  the app auto-enters picture-in-picture (mic RemoteAction included); tap to expand. Full screen, a tap on him makes him listen,
  or stops him if he's busy (`onTap`). `FaceWords`: his words above him in step with his voice (`Saying`, from the brain's `live` frames), theirs below.
  Leaving full screen (PiP too) ends his listening; his name wakes him again.
- Called while locked: `assist/LockFace.kt` puts `ui/LockFaceActivity.kt` over the lock screen (`?quiet=1`: anyone can see it, so the only
  words are those being said aloud, and none with earphones or anything else connected: `AudioOut`), unless the phone is covered or face down. It never opens anything under the lock: `LockFace.unlock { … }` brings up Android's own
  unlocking and does the rest after it, or forgets it. The brain is told `waiting: "unlock"` and says so.
- Engaged: the face's onStart/onStop sends `{"type":"engaged","active":bool}` — full-screen/PiP
  parks the brain's workshop for snappy turns (session-scoped on the brain; `Net` re-asserts the
  flag on reconnect). Engagement, not location — never wire this to presence/geofencing.
- Wake word ("hey crumpet"): on-device, `audio/WakeWordDetector.kt` (a Kotlin port of the shell's
  wyoming-openwakeword 3-model tflite pipeline; models bundled in `assets/oww/`, same files the desk
  shell runs — audio only leaves the phone AFTER detection, same rule as the satellites).
  `audio/HandsFreeLoop.kt` runs the mic ONLY while `FaceActivity` is on screen (incl. PiP) — that's
  the battery deal, no background mic service — wakes → chirps → captures with silence endpointing →
  `VoiceSession.sendWav`. Retune with the `threshold` (shell default 0.5). **Gotcha:** the loop must
  NOT read the mic while a turn is in flight — TtsPlayer holds audio focus + plays the reply, and
  reading then can error the AudioRecord and kill the thread (the ear froze after one wake). It checks
  `VoiceSession.state` BEFORE reading and sleeps through the turn. `FaceActivity` drives the phone's
  own face locally from `listening`+`VoiceSession.state` (not brain frames — those lagged behind STT),
  and bounded-restarts the ear on an unexpected stop.
- Voice timing (the "gap" audit): `adb logcat -s VoiceTiming` shows the client half (capture ms,
  send→reply, tts fetch); the brain logs the server half (stt/think/tts/total) via `crumpet-brain.sh logs`.
- Conversation mode: one "hey crumpet" opens a back-and-forth — `HandsFreeLoop.converse` captures the
  first utterance, then FOLLOW-UPS with no wake word until the user is silent for the follow-up window
  OR the brain says the chat's closed. Ending policy is SHARED brain-side (`core/conversation.py`): the
  `/voice` reply carries `end_conversation` (true on a stop phrase like "no follow up"), which the loop
  reads via `VoiceSession.lastTurnEndedConversation`. Silence endpointing stays LOCAL (zero latency) —
  only the deliberate stop consults the brain. `VoiceSession.sendWav` sets Thinking synchronously so the
  loop can wait out each turn without touching the mic (the freeze guard).
- Device actions: `{"type":"action","id","verb",…}` in → `push/ActionRunner.kt` (the
  AUTHORITATIVE verb allowlist: `navigate` builds `google.navigation:`/`geo:` URIs from a plain
  place string, `media` sends media-key events; unknown verbs refused) → honest
  `{"type":"action_ack","id","ok"}` back (navigate nacks when the app isn't visible — Android
  silently drops background activity starts). Never execute a URI/intent from the wire.
- Presence (`geo/`): the user's places (Home/Office/Gym) live ONLY on the phone — encrypted at
  rest with a Keystore key (`PlacesStore.SealedBox`) and `allowBackup=false` keeps them (and the
  token) out of cloud backups. `PresenceWorker` (15-min WorkManager + kicks on open/reconnect/
  places-edit) takes ONE platform-LocationManager fix, classifies it in `PresenceCheck` (pure,
  unit-tested: enter at radius, exit at radius×1.6 hysteresis, a >200 m-accuracy fix can never
  prove an exit), geocodes a town only when leaving somewhere (guarded — a degoogled phone may
  have no geocoder → bare "away"), queues `{state,label,area,at}` events in a persisted outbox
  and drains them to `POST /presence` (batch; shape = crumpet `core/presence.py`). DELIBERATELY
  not Play services' GeofencingClient — the user chose a fully local implementation; don't
  "upgrade" it. Pause switch + places UI: `ui/screens/PlacesScreen.kt` (from Settings). Push
  notifications are `VISIBILITY_PRIVATE` (presence-derived nudges stay off the lock screen).
  Coordinates NEVER cross the wire; threat model: crumpet `docs/backlog/presence.md`.
- Design + rationale: `docs/backlog/phone-companion.md` in the Crumpet repo.

## Status
v1 builds (debug APK). Not yet device-tested — needs a real phone for the Health Connect grant flow,
push, and the pairing round-trip. Calendar (2026-07-13) = full view + quick-add via the brain API;
per-event reminder notifications are deliberately deferred (the user parked "alarm-based" features).

- **Inbox** (`ui/InboxViewModel.kt`, `InboxScreen.kt`): the brain words the cards and picks the buttons (`core/inbox.py` there), the app only draws
  them, so new kinds need no release. A press sends the card's `stamp` back; a changed card does nothing. Never stored on the phone.
  A button with `app` downloads that app from the brain (`/admin/app/<file>`) and hands it to Android's installer. A link it doesn't know says so.
- **Permissions** live in one place, `ui/components/SetupCard.kt`: add a new one to `Need` and it joins the run-through. It only shows what's missing.
