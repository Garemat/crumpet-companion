"""The release check: install the app on a virtual phone, use it like a person would, and fail if anything is off.

    python smoke/check.py --apk new.apk --package io.github.garemat.crumpet [--over previous.apk] [--serial emulator-5554] [--part chat]

With --over, the previous version is installed and paired first and the new one goes on top, as it does on the real phone.
Screenshots land in smoke/shots. It can't judge the microphone, the wake word, battery use or GrapheneOS."""
import argparse
import html
import json
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).parent
SHOTS = HERE / "shots"
TUNNEL = "10.99.0.1"
problems: list[str] = []


def adb(*args, binary=False):
    out = subprocess.run([ADB, *(["-s", SERIAL] if SERIAL else []), *args], capture_output=True, timeout=120)
    return out.stdout if binary else (out.stdout + out.stderr).decode(errors="replace")


def sh(*args):
    return adb("shell", *args)


def screen():
    """Everything on screen: (words, kind, box). An icon's description counts as its words."""
    for _ in range(4):
        sh("uiautomator", "dump", "/sdcard/ui.xml")
        found = []
        for node in re.findall(r"<node [^>]*>", sh("cat", "/sdcard/ui.xml")):
            a = {k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', node)}
            found.append((a.get("text") or a.get("content-desc", ""), a.get("class", ""),
                          tuple(map(int, re.findall(r"\d+", a.get("bounds", "0,0,0,0"))))))
        frozen = next((text for text, *_ in found if "isn't responding" in text or "keeps stopping" in text), "")
        if frozen and "Crumpet" not in frozen:  # the phone's own launcher does this on a slow machine
            print("     (closed:", frozen + ")")
            tap(next(box for text, _, box in found if text in ("Close app", "Wait", "OK")))
            continue
        if found:
            return found
        time.sleep(.5)  # it refuses while something is animating
    return []


def see(words, seconds=12):
    """The box of the lowest thing showing these words, once it's there."""
    end = time.monotonic() + seconds
    while True:
        boxes = [box for text, _, box in screen() if words.lower() in text.lower()]
        if boxes:
            return max(boxes, key=lambda b: b[1])
        if time.monotonic() > end:
            return None


def tap(box):
    sh("input", "tap", str((box[0] + box[2]) // 2), str((box[1] + box[3]) // 2))
    time.sleep(.6)


def swipe_up():
    sh("input", "swipe", "500", "1500", "500", "600", "200")
    time.sleep(.5)


def scroll_to(words):
    """Phones differ in height: what's on screen on one is below the fold on another."""
    for _ in range(6):
        if box := see(words, 1):
            return box
        swipe_up()
    return see(words, 2)


def shot(name):
    (SHOTS / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def check(ok, what):
    print("ok  " if ok else "FAIL", what, flush=True)
    if not ok:
        problems.append(what)
        shot(f"problem-{len(problems)}")
    return ok


def process():
    return sh("pidof", PACKAGE).strip()


def brain(path="/seen"):
    return json.load(urllib.request.urlopen(f"http://127.0.0.1:8810{path}", timeout=12))


def launch(*extra):
    sh("am", "start", "-W", "-n", f"{PACKAGE}/io.github.garemat.crumpet.MainActivity", *extra)


def keyboard_away():
    if "mInputShown=true" in sh("dumpsys", "input_method"):
        sh("input", "keyevent", "4")
        time.sleep(.5)


def tab(name):
    keyboard_away()  # some phones leave it up, over the tabs
    box = see(name)
    if check(box, f"there is a {name} tab"):
        tap(box)


def settings():
    """Behind his picture on Today; versions up to 0.26 had a tab for it."""
    if box := see("Today", 1) or see("Home", 1):
        tap(box)
    box = see("Settings", 3)
    if not box:  # Today was left scrolled down, and his picture is at the top
        sh("input", "swipe", "500", "600", "500", "1500", "200")
        sh("input", "swipe", "500", "600", "500", "1500", "200")
        box = see("Settings")
    if check(box, "there is a way to Settings"):
        tap(box)


def pair():
    settings()
    if not check(wait_for(lambda: sum(kind.endswith("EditText") for _, kind, _ in screen()) >= 2, 12), "Settings asks where he is"):
        return
    for n, words in enumerate((f"http://{TUNNEL}:8810", "smoke-token")):
        fields = [box for _, kind, box in screen() if kind.endswith("EditText")]
        tap(fields[n])
        sh("input", "text", words)
        sh("input", "keyevent", "111")  # put the keyboard away without going back
        time.sleep(.5)
    tap(see("Save & connect"))
    for _ in range(20):
        if "smoke-token" in str(brain()["tokens"]):
            return check(True, "it pairs and connects")
        time.sleep(.5)
    check(False, "it pairs and connects")


def install(apk):
    said = adb("install", "-r", "-g", apk)  # -g: permissions already granted, as on the real phone
    if "Success" not in said:
        sys.exit(f"FAIL couldn't install {apk}: {said[-400:]}")


def do(verb, **what):
    return brain("/do?" + urllib.parse.urlencode(dict(verb=verb, **what)))


def ringing():
    return "alarm.RingService" in sh("dumpsys", "activity", "services", PACKAGE)


def wait_for(what, seconds):
    end = time.monotonic() + seconds
    while not (ok := what()) and time.monotonic() < end:
        time.sleep(.5)
    return ok


def alarms():
    """One he set shows and can be turned off; one that's due wakes the phone, snoozes, comes back and stops."""
    def at(seconds):
        return int(sh("date", "+%s")) * 1000 + seconds * 1000
    later = dict(key="7-later", at=at(8 * 3600), label="Dentist", why="Dentist at 09:00, 20 minutes' drive", tell=True)
    check(do("alarms", query=json.dumps([later])), "the phone takes the alarms")
    check("Alarm set for" in sh("dumpsys", "notification", "--noredact"), "one he set late at night is mentioned quietly")
    tab("Today")
    if check(scroll_to("20 minutes' drive"), "Today shows it, and why"):
        shot("alarm")
        tap(see("Dentist alarm"))
        check(wait_for(lambda: brain().get("alarm"), 4) and brain()["alarm"][-1] == dict(type="alarm", key="7-later", on=False), "it can be turned off there")
        check(do("alarms", query=json.dumps([later])) and wait_for(lambda: brain()["phone"][-1]["next"] == 0, 4), "and stays off when the list comes again")
    sh("cmd", "media_session", "volume", "--stream", "4", "--set", "1")
    do("alarms", query=json.dumps([dict(key="8-now", at=at(9), label="Up you get", why="Gym at 05:30")]))
    sh("input", "keyevent", "223")  # asleep
    if not check(wait_for(ringing, 20), "an alarm goes off with the screen off"):
        return
    check(see("Up you get", 6), "it fills the screen")
    shot("ringing")
    rang = lambda: (brain().get("ringing") or [{}])[-1]
    check(wait_for(lambda: rang().get("on") and rang()["label"] == "Up you get", 6), "the brain hears it's ringing, for his other faces")
    check(re.search(r"usage=USAGE_ALARM.*state:started|state:started.*usage=USAGE_ALARM", sh("dumpsys", "audio")), "it makes a noise")
    volume = re.search(r"STREAM_ALARM:.*?streamVolume:(\d+)", sh("dumpsys", "audio"), re.S)
    check(volume and int(volume[1]) >= 3, "even with the alarm volume turned down")
    tap(see("Snooze"))
    check(wait_for(lambda: not ringing(), 4), "Snooze quietens it")
    check(wait_for(lambda: rang().get("on") is False, 4), "and hears it stop")
    check(wait_for(lambda: brain()["phone"][-1]["next"] > at(400), 4), "and it's coming back")
    sh("input", "keyevent", "223")
    do("alarms", query=json.dumps([dict(key="9-timer", at=at(5), label="Rice", timer=True)]))
    if check(wait_for(ringing, 15) and see("Rice", 6), "a timer goes off"):
        check(not see("Snooze", 0), "with nothing to snooze")
        tap(see("Stop"))
        check(wait_for(lambda: not ringing(), 4), "Stop stops it")
    # With the phone in use there's always a way to stop it: swipe it away, open the app, or ask him.
    def goes_off(key, **what):
        sh("input", "keyevent", "224")
        sh("wm", "dismiss-keyguard")
        sh("input", "keyevent", "3")
        do("alarms", query=json.dumps([dict(key=key, at=at(5), label="In use", **what)]))
        return check(wait_for(ringing, 15), f"one goes off with the phone in use ({key})")
    if goes_off("10-swipe"):
        time.sleep(2)
        sh("cmd", "statusbar", "expand-notifications")
        if check(box := see("In use", 5), "its notification is there"):
            x, y = (box[0] + box[2]) // 2, (box[1] + box[3]) // 2
            sh("input", "swipe", str(x), str(y), str(x + 700), str(y), "120")
            # Some versions of Android won't let it go. Then its button has to be there still: never a noise with nothing to stop it.
            if not wait_for(lambda: not ringing(), 5):
                tap(see("Stop", 3) or (0, 0, 2, 2))
            check(wait_for(lambda: not ringing(), 4), "swiping it away quietens it, or leaves the Stop button")
        sh("cmd", "statusbar", "collapse")
    if goes_off("11-app", timer=True):
        launch()
        if check(see("Stop", 6) and see("In use", 2), "opening the app shows it"):
            shot("ringing-in-app")
            sh("input", "keyevent", "3")
            launch()
            tap(see("Stop", 6))
            check(wait_for(lambda: not ringing(), 4), "and stops it, even after leaving it once")
            check(see("Today", 6), "and then there's the app")
    if goes_off("12-ask"):
        check(do("alarm_stop") and wait_for(lambda: not ringing(), 4), "he can stop it when asked")
        check(do("alarm_stop") is False, "and says when there's nothing to stop")
    sh("pm", "revoke", PACKAGE, "android.permission.POST_NOTIFICATIONS")  # this closes the app
    launch()
    sh("cmd", "role", "add-role-holder", "android.app.role.ASSISTANT", PACKAGE)
    time.sleep(4)
    if goes_off("13-unseen"):
        check(see("Stop", 6), "with notifications off it still fills the screen, for the phone's assistant")
        tap(see("Stop", 1) or (0, 0, 2, 2))
        check(wait_for(lambda: not ringing(), 4), "and stops")
    sh("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    sh("cmd", "role", "remove-role-holder", "android.app.role.ASSISTANT", PACKAGE)
    # One that's snoozed, for the end.
    if goes_off("8-now"):
        do("alarms", query="[]")
        sh("cmd", "statusbar", "expand-notifications")
        tap(see("Snooze", 5) or (0, 0, 2, 2))
        sh("cmd", "statusbar", "collapse")
    do("alarms", query="[]")
    check(do("volume", control="media", query="50") and do("open_app", query="no such app") is False, "he can turn it up, and says when he couldn't")
    check(brain().get("phone"), "it says when it's picked up and put down")
    sh("input", "keyevent", "224")
    sh("wm", "dismiss-keyguard")
    launch()
    tab("Today")
    if check(scroll_to("In use, snoozed"), "Today shows the snoozed one"):
        tap(see("In use alarm"))
        check(wait_for(lambda: brain()["phone"][-1]["next"] == 0, 4), "and it can be turned off")


def texts():
    """A name finds its number, and a text goes out once, however often it's asked for. Virtual phones only text each other."""
    for uri, *what in (("raw_contacts", "account_type:n:", "account_name:n:"),
                       ("data", "raw_contact_id:i:1", "mimetype:s:vnd.android.cursor.item/name", "data1:s:Robin\\ Smoke"),
                       ("data", "raw_contact_id:i:1", "mimetype:s:vnd.android.cursor.item/phone_v2", "data1:s:07700900123", "data2:i:2")):
        sh("content", "insert", "--uri", f"content://com.android.contacts/{uri}", *(x for w in what for x in ("--bind", w)))
    found = brain("/contacts?name=robin")
    if check(found["status"] == "ok" and [(c["name"], c["kind"]) for c in found["items"]] == [("Robin Smoke", "mobile")], "a name finds the contact"):
        check(brain("/contacts?name=0770")["items"] == [] and brain("/contacts?name=nobody")["items"] == [], "and only a name does")
    words = "Running ten minutes late, " + "sorry. " * 30  # more than one message long
    text = json.dumps(dict(key="1-0", to="07700900123", words=words))
    before = sh("content", "query", "--uri", "content://sms", "--projection", "body").count("ten minutes late")
    check(do("text", query=text) is True, "a text is sent, and it says so")
    again = do("text", query=text)  # no answer: it can't say it wasn't sent
    sent = sh("content", "query", "--uri", "content://sms", "--projection", "body").count("ten minutes late")
    check(again is None and sent - before == 1, "the same one never goes twice")
    check(do("text", query="junk") is False, "and nonsense isn't sent")


def replies():
    """A chat app he has never heard of: its message is answered through its own reply box, once, and after its notification has gone too."""
    apk = HERE.parent / "chatapp/build/outputs/apk/debug/chatapp-debug.apk"
    if not check(apk.exists(), "the pretend chat app is built (./gradlew :chatapp:assembleDebug)"):
        return
    adb("install", "-r", "-g", str(apk))
    def write(who, text):
        sh("am", "broadcast", "-n", "io.github.garemat.pretendchat/.Chat", "-a", "write", "--es", "who", who, "--es", "text", f"'{text}'")
    def heard():
        return re.findall(r"PretendChat: (.*)", sh("logcat", "-d", "-s", "PretendChat:I"))
    chats = lambda: [c for c in brain("/contacts?verb=chats")["items"] if c["app"] == "Pretend Chat"]
    write("Sam", "Are you about on Friday?")
    if not check(wait_for(chats, 8) and [(c["title"], c["group"]) for c in chats()] == [("Sam", False)], "a chat that has written can be answered"):
        return
    to = chats()[0]["chat"]
    check(do("reply", query=json.dumps(dict(key="1-0", to=to, words="Friday works"))) is True, "a reply is taken by the app")
    check(wait_for(lambda: heard() == ["Sam|Friday works"], 5), "and it's the right words in the right chat")
    check(do("reply", query=json.dumps(dict(key="1-0", to=to, words="Friday works"))) is None and len(heard()) == 1, "the same one never goes twice")
    sh("am", "broadcast", "-n", "io.github.garemat.pretendchat/.Chat", "-a", "clear")
    time.sleep(1)
    check(do("reply", query=json.dumps(dict(key="2-0", to=to, words="See you"))) is True and wait_for(lambda: heard()[-1:] == ["Sam|See you"], 5),
          "it still can be once the notification has gone")
    check(do("reply", query=json.dumps(dict(key="3-0", to="nowhere", words="Hi"))) is False, "a chat it doesn't know is refused")


def work_calendar():
    """Another app's calendar on the phone: once it's picked, he's told when they're busy, and never with what."""
    def put(uri, **what):
        bind = [x for k, v in what.items() for x in ("--bind", f"{k}:{'i' if isinstance(v, int) else 's'}:{v}")]
        sh("content", "insert", "--uri", f"'content://com.android.calendar/{uri}?caller_is_syncadapter=true&account_name=work&account_type=LOCAL'", *bind)
    sh("content", "delete", "--uri", "content://com.android.calendar/calendars", "--where", "\"calendar_displayName='Smoke Office'\"")  # from an earlier run
    put("calendars", name="Work", calendar_displayName="Smoke\\ Office", account_name="work", account_type="LOCAL", ownerAccount="work", calendar_access_level=700, sync_events=1, visible=1)
    row = re.search(r"_id=(\d+), calendar_displayName=Smoke Office", sh("content", "query", "--uri", "content://com.android.calendar/calendars", "--projection", "_id:calendar_displayName"))
    if not check(row, "the pretend work calendar is there"):
        return
    noon = (int(sh("date", "+%s")) // 86400 + 2) * 86400 + 12 * 3600
    for title, hour, free in (("Project\\ Walrus", 0, 0), ("Lunch\\ Walrus", 3, 1)):
        put("events", calendar_id=int(row[1]), title=title, dtstart=f"{(noon + hour * 3600)}000", dtend=f"{(noon + (hour + 1) * 3600)}000", eventTimezone="UTC", availability=free)
    settings()
    check(scroll_to("So he can plan round your meetings") and not brain().get("busy"), "nothing is said until they choose a calendar")
    tap(next(b for text, _, b in screen() if text == "Choose"))
    if check(see("Which one is work?") and see("Smoke Office"), "it asks which one"):
        tap(see("Smoke Office"))
        check(see("1 busy time in the next two weeks"), "it says how many busy times it found")
        shot("work-calendar")
        when = [time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(noon + h * 3600)) for h in (0, 1)]
        check(brain()["busy"][-1] == dict(days=14, busy=[when]), "he's told the time of the meeting, not of what's marked free")
        check("Walrus" not in json.dumps(brain()), "and never what it is")
        tap(next(b for text, _, b in screen() if text == "Change"))
        tap(see("Stop using it"))
        check(see("So he can plan round your meetings") and brain()["busy"][-1] == dict(days=0, busy=[]), "and he forgets it when they stop")


def words_below():
    """Whether there's writing under him. The screen can't be read as text while it changes, so this looks for the light of it."""
    raw = adb("exec-out", "screencap", binary=True)
    wide, tall = int.from_bytes(raw[:4], "little"), int.from_bytes(raw[4:8], "little")
    pixels = raw[len(raw) - wide * tall * 4:]
    strip = pixels[int(tall * .8) * wide * 4:int(tall * .95) * wide * 4]
    return sum(r > 180 and g > 180 and b > 180 for r, g, b in zip(strip[::4], strip[1::4], strip[2::4])) > 200


def lock_face():
    """Him over the lock screen. It can't be called by name here, so it's opened as the wake word would."""
    top = lambda: (re.findall(r"topResumedActivity=.*? (\S+/\S+)", sh("dumpsys", "activity", "activities")) or [""])[0]
    locked = lambda: "isKeyguardShowing=true" in sh("dumpsys", "window") or "mDreamingLockscreen=true" in sh("dumpsys", "window")

    def called():
        sh("input", "keyevent", "3")
        sh("input", "keyevent", "223")
        time.sleep(1.5)
        sh("am", "start", "-n", f"{PACKAGE}/io.github.garemat.crumpet.ui.LockFaceActivity")
        return wait_for(lambda: "LockFace" in top(), 6)
    # The chat's part sees to both of these, on a phone that has had it. Android explains full screen the first time, over the top of him.
    sh("settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    sh("pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    sh("locksettings", "set-pin", "1234")
    try:
        if not check(called() and locked(), "called while it's locked, he's over the lock screen, and it stays locked"):
            return
        him = see("Tap to talk", 10)
        if not check(him, "he can be tapped there"):
            return
        check(not words_below(), "there's nothing to read on him")
        tap(him)
        check(wait_for(words_below, 8), "what he hears is there to check, on a locked phone")
        shot("locked-hearing")
        check(wait_for(lambda: not words_below(), 15), "and it doesn't stay there")
        if "LockFace" not in top():
            called()
        check(do("open_app", query="Settings") == "unlock", "an app he's asked for waits for the unlock")
        time.sleep(1.5)
        check(".settings/" not in top(), "it isn't opened under the lock")
        sh("input", "text", "1234")
        sh("input", "keyevent", "66")
        check(wait_for(lambda: ".settings/" in top(), 8) and not locked(), "and opens once it's unlocked")
        check(called() and do("open_app", query="Settings") == "unlock", "asked again")
        time.sleep(1.5)
        sh("input", "keyevent", "4")
        time.sleep(1.5)
        check(locked() and ".settings/" not in top(), "called off, nothing opens")
        check(wait_for(lambda: "LockFace" not in top(), 20) and locked(), "and he goes away by himself")
    finally:
        sh("locksettings", "clear", "--old", "1234")
        sh("input", "keyevent", "224")
        sh("wm", "dismiss-keyguard")
        launch()


def picture():
    """A picture he sends opens as big as the screen, and is only saved when asked."""
    def saved():
        return "garden" in sh("ls", "/sdcard/Download")
    brain("/offer")
    if not check(box := see("Image from Crumpet", 10), "a picture he sends shows in the chat"):
        return
    tap(box)
    w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm", "size")).groups())
    big = next((b for text, _, b in screen() if text == "The garden plan" and b[3] - b[1] > h * .7), None)
    if check(big, "touching it shows it as big as the screen"):
        check(not saved(), "without saving it")
        shot("picture")
        tap(see("Save"))
        check(wait_for(saved, 6), "Save puts it in Downloads")
        tap(see("Save"))  # a second one, to send two with
        check(wait_for(lambda: sh("ls", "/sdcard/Download").count("garden") == 2, 6), "and a second copy beside it")
        tap(see("Close"))
        check(see("Image from Crumpet"), "and closing it leads back to the chat")


def chat():
    """Today, the chat, and him filling the screen."""
    check(not see("isn't responding", 0), "it isn't frozen")
    check(see("Dentist"), "Today shows the calendar")
    check(see("free till lunch"), "Today shows his last message")
    check(not see("**", 0), "Today shows it without stray asterisks")
    shot("today")
    swipe_up()
    if not see("free till lunch", 1):  # on a tall screen there may be nothing to scroll
        tab("Today")
        check(see("free till lunch", 4), "tapping Today again goes back to the top")
    tap(see("free till lunch"))
    check(see("Message"), "tapping his message opens the chat")

    # Chat: his side, then a message there and back.
    check(see("30%"), "Chat shows the conversation")
    box = [b for _, kind, b in screen() if kind.endswith("EditText")]
    if check(box, "Chat has somewhere to type"):
        tap(box[-1])
        sh("input", "text", "smoke%stest")
        send = see("Send", 4)
        if check(send, "Chat has a send button"):
            tap(send)
            check(see("Heard you: smoke test"), "a message gets a reply")
            reply_to("30%")
            # A voice turn shows up while it's going on, and is then replaced by the finished one.
            tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
            sh("input", "text", "talk")
            tap(see("Send", 4))
            check(see("is it raining", 4) and see("Only a drizzle.", 2), "a voice turn shows up as it happens")
            check(see("Take a coat", 14), "the whole answer takes its place")
            check(sum("Only a drizzle" in text for text, *_ in screen()) == 1, "and it's there once")
            # The connection dies as a message goes: once before it gets there, once after.
            for words, sign in (("drop before", "Heard you: drop before"), ("drop after", "Got that one.")):
                tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
                sh("input", "text", words.replace(" ", "%s"))
                tap(see("Send", 4))
                check(see(sign, 25), f"a message sent as the connection dies still gets there ({words})")
                time.sleep(1)
                check(sum(text == words for text, *_ in screen()) == 1 and brain()["messages"].count(words) == 1, "once")
                shot(words.replace(" ", "-"))
        sh("input", "keyevent", "111")
        time.sleep(.5)
    picture()
    send_files()
    # Tapping to talk: the words show as they're said, and the tap still decides when it's over.
    keyboard_away()
    mine = see("drop after", 4)
    if check(mine, "their own message is there"):
        pull(mine, -500)
        check(see("Replying to yourself", 4), "pulling it the other way replies to that")
        keyboard_away()
    mic = see("Talk to Crumpet", 4)
    if check(mic, "Chat has a microphone"):
        tap(mic)
        check(see("put the kettle on and tell me when it has boiled", 30), "their words show as they say them")
        shot("hearing")
        tap(see("Stop and send", 4))
        check(see("Talk to Crumpet", 8) and not see("put the kettle on and tell", 0), "and go once he's answered")
        about = brain().get("spoken_about") or {}
        check(about.get("text") == "drop after" and about["mine"] and not see("Replying to", 0), "a spoken reply says which message it's to")
    shot("chat")
    # Full screen: a tap on him listens, another stops him.
    if check(see("Full-screen Crumpet", 4), "Chat has a full-screen button"):
        tap(see("Full-screen Crumpet", 4))
        if got := see("Got it", 4):  # Android explains full screen, once per phone, over the top of him
            tap(got)
        him = see("Tap to talk", 15)
        if check(him, "he fills the screen"):
            # He never keeps still, which makes reading the screen slow: go by what he sends of what he hears.
            hears = lambda: brain().get("pieces", 0)
            time.sleep(1)
            before = hears()
            tap(him)
            check(wait_for(lambda: hears() > before, 5), "a tap on him starts him listening")
            shot("face-listening")
            tap(him)
            time.sleep(1)
            before = hears()
            time.sleep(2)
            check(hears() == before, "and another stops him")
            tap(him)
            check(wait_for(lambda: hears() > before, 5), "he listens again")
            sh("input", "keyevent", "3")
            time.sleep(1.5)
            before = hears()
            time.sleep(2)
            check(hears() == before, "leaving full screen stops him listening")
            # He's in the little window now, on top of everything: put it away.
            floating = re.search(r"taskId=(\d+):[^\n]*FaceActivity", sh("am", "stack", "list"))
            if check(floating, "he carries on in the little window"):
                sh("am", "stack", "remove", floating[1])
            launch()
            tap(see("Full-screen Crumpet", 8))
            see("Tap to talk", 10)
        sh("input", "keyevent", "4")
        check(see("Full-screen Crumpet", 8), "and back leads to the chat")


def inbox():
    """The calendar, and everything that waits for a yes."""
    if sh("ls", "/sdcard/Download").count("garden") < 2:  # the chat's part leaves two; on a phone of its own, get them here
        tab("Chat")
        picture()
    tab("Today")
    tap(see("Dentist"))
    check(see("+ Add"), "tapping the next event opens the calendar")
    shot("calendar")
    # The Inbox: one yes, and a switch.
    tab("Today")
    box = see("4 things need a yes or no")
    if check(box, "Today says what's waiting"):
        tap(box)
        check(see("Friday works for me"), "the Inbox shows the whole reply")
        shot("inbox")
        tap(next(b for text, _, b in screen() if text == "Send"))
        check(see("Sent to Sam"), "pressing Send says it's sent")
        check(brain()["pressed"] == [["mail-1", "send", ""]], "it sent that one, once")
        # One running on the PC, shown here.
        tap(scroll_to("Try it here"))
        if check(see("A phone on the PC", 15), "an app he's built opens on the PC's phone, inside this one"):
            sh("input", "keyevent", "4")
            check(see("Went back in the app"), "Back belongs to the app being tried")
            shot("live")
            tap(see("Close"))
            check(see("Release Garden Planner?"), "closing it leads back to the card")
        # An app he's built, downloaded from him: Android's own installer has the last word.
        tap(scroll_to("Try it first"))
        asking = lambda: "packageinstaller" in sh("dumpsys", "activity", "activities").split("ResumedActivity", 1)[-1][:300]
        check(wait_for(asking, 90), "an app he's built downloads, and Android asks about installing it")
        see("Cancel", 10)  # it's there a moment before it can be seen, and a Back in between is lost
        shot("install")
        for _ in range(3):
            sh("input", "keyevent", "4")
            if wait_for(lambda: not asking(), 4):
                break
        launch()
        tab("Today")
        tap(see("3 things need a yes or no"))
        check([p[1] for p in brain()["pressed"]] == ["send", "live"], "trying it isn't releasing it")
        answer_card()
        tab("Inbox")
        tap(scroll_to("Play it"))
        check(wait_for(lambda: brain().get("played"), 8) and not see("couldn't get that recording", 1), "a card's recording plays")
        tap(scroll_to("Water the lawn"))
        check(see("Sent to Sam") and brain()["pressed"][-1] == ["hear-1", "second", ""], "and what was really said is one tap")
        switch = [b for _, kind, b in screen() if kind.endswith("Switch") or kind.endswith("CheckBox")] or [see("Chatting on Discord")]
        w = int(re.search(r"(\d+)x", sh("wm", "size"))[1])
        row = see("Chatting on Discord")
        tap(switch[-1] if switch[-1] != row else (w - 130, row[1], w - 90, row[3] + 40))
        time.sleep(1)
        check(brain()["discord"] is False, "the Discord switch works")


def today():
    """What Today leads to: health, transcripts, and what he knows."""
    tab("Today")
    tap(scroll_to("steps"))
    check(see("Nutrition"), "tapping the health figures opens Health")
    shot("health")

    # A transcript, from the button to a name on a voice.
    tab("Today")
    box = scroll_to("Have a conversation written down")
    if check(box, "Today leads to the transcripts"):
        tap(box)
        tap(see("Start transcribing"))
        check(see("Transcribing, 0:0"), "it says it's recording")
        time.sleep(7)
        check(brain()["sound"] >= 5 * 16000, "the sound goes as it's recorded")
        shot("transcribing")
        tap(see("Stop"))
        check(see("About digging the garden", 15), "the finished transcript is listed")
        check(brain()["ended"] == 1, "it said that was the end, once")
        tap(see("About digging the garden"))
        tap(see("Speaker 1"))
        time.sleep(1)
        tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
        sh("input", "text", "Hannah")
        tap(see("Save"))
        check(see("Hannah") and brain()["renamed"] == [["Speaker 1", "Hannah"]], "a voice can be given a name")
        shot("transcript")
        sh("input", "keyevent", "4")
        check(see("Start transcribing"), "back goes to the list")

    # What he knows: a topic on the map, a note put right, one forgotten and brought back.
    tab("Today")
    box = scroll_to("See what he knows about you")
    if check(box, "Today leads to his memory"):
        tap(box)
        def bubble(x, y):
            at = see("Map of ")
            scale = min((at[2] - at[0]) / 1000, (at[3] - at[1]) / 1000, 1.15 * int(re.search(r"(\d+)", sh("wm", "density"))[1]) / 160)
            x, y = int((at[0] + at[2]) / 2 + (x - 500) * scale), int((at[1] + at[3]) / 2 + (y - 500) * scale)
            tap((x, y, x, y))
            time.sleep(1)  # it grows as it opens
        if check(see("Map of 2 topics"), "the map is drawn"):
            shot("memory")
            bubble(300, 300)
            check(see("Grows tomatoes") and see("Can't stand olives") and not see("banjo", 0), "opening a group shows everything in it")
            shot("memory-group")
            bubble(700, 500)
            check(see("Grows tomatoes") and not see("Can't stand olives", 0), "and one topic in it, only its own")
            shot("memory-topic")
            tap(see("Back"))
            tap(see("Can't stand olives"))
            check(see("Both about dinner"), "a note says what it's linked to, and why")
            tap(see("Move"))
            check(see("When it matters") and not see("Who's who.", 0), "but not to where who's who is kept")
            tap(see("When it matters"))
            check(see("Moved.") and brain()["remembered"][-1] == ["2", "place", "recall"], "a note can be moved")
            sh("input", "keyevent", "4")
            check(see("Tap a group"), "back goes to the whole map")
        tap(see("List"))
        tap(see("On Messenger: Captain"))
        check(see("That's someone else") and not see("Topics", 0), "who somebody is in a chat has buttons of its own")
        shot("memory-who")
        tap(see("That's someone else"))
        check(see("Who is it?"), "and asks who it is")
        sh("input", "text", "Alex")
        tap(see("Save"))
        check(see("Got it, that's Alex.") and brain()["remembered"][-1] == ["1000000004", "who", "Alex"], "somebody can be put right")
        tap(see("banjo"))
        shot("memory-list")
        tap(see("Forget"))
        check(see("Undo") and not see("banjo", 0), "a note can be forgotten")
        tap(see("Undo"))
        check(see("banjo"), "and brought back")


def set_up():
    """Settings, what Android has to allow, messages, updates, and rough handling."""
    first = process()
    settings()
    check(see("Connected"), "Settings says it's connected")
    shot("settings")
    check(not see("Device token", 0), "the address and token are tucked away once it's paired")
    check(see("Finish setting up", 2), "Settings lists what Android still has to allow")
    check(not see("So he can hear you", 0), "it doesn't ask for a permission it has")
    check(see("Phone assistant", 2), "it asks to be the phone's assistant")
    # Allow the rest behind its back, as if the user had just been through Android's settings.
    listener = f"{PACKAGE}/io.github.garemat.crumpet.notify.NotificationReader"
    service = f"{PACKAGE}/io.github.garemat.crumpet.assist.CrumpetInteractionService"
    sh("input", "keyevent", "3")
    sh("cmd", "notification", "allow_listener", listener)
    sh("appops", "set", PACKAGE, "REQUEST_INSTALL_PACKAGES", "allow")
    sh("settings", "put", "secure", "voice_interaction_service", service)
    sh("settings", "put", "secure", "assistant", service)
    time.sleep(1.5)
    launch()
    check(see("Talking to him"), "it comes back to Settings")
    check(not see("Finish setting up", 0), "the setup list goes away once it's all allowed")
    shot("settings-done")
    check(do("quiet", control="on") and sh("settings", "get", "global", "zen_mode").strip() != "0", "he can turn on Do Not Disturb")
    check(do("quiet", control="off") and sh("settings", "get", "global", "zen_mode").strip() == "0", "and off")
    # Locked and unlocked again. The lock screen sends that itself, and for months the app never heard it.
    sh("locksettings", "set-disabled", "false")
    sh("input", "keyevent", "223")
    if check(wait_for(lambda: brain().get("phone", [{}])[-1].get("on") is False, 6), "he's told the phone was put down"):
        sh("input", "keyevent", "224")
        time.sleep(1)
        sh("wm", "dismiss-keyguard")
        check(wait_for(lambda: brain()["phone"][-1]["on"] is True, 6), "and that it was picked up and unlocked")
    # A message he's asked about after it was read, and what must never be kept. (Android won't post one for root.)
    def post(tag, who, text):
        sh(f"su shell cmd notification post -S messaging --conversation 'Banjo Club' --message '{who}:{text}' {tag} x")
    post("one", "Cinnamon", "Practice Friday at 7?")
    post("two", "Cinnamon", "Your login code is 482913")
    time.sleep(3)
    sh("cmd", "statusbar", "expand-notifications")
    time.sleep(1)
    box = see("Clear all", 3)
    if box:
        tap(box)
    sh("cmd", "statusbar", "collapse")
    kept = brain("/messages").get("items", [])
    if check(any("Practice Friday" in m["text"] and m["title"] == "Banjo Club" for m in kept), "a message is kept once its notification has gone"):
        check(not any("482913" in m["text"] for m in kept), "a login code isn't")
    replies()
    launch()
    if check(scroll_to("Delete the messages he's kept"), "Settings can delete what's kept"):
        tap(see("Delete the messages he's kept"))
        check(see("Deleted") and not brain("/messages").get("items"), "and does")
    # Over another app, the same in the little window.
    sh("input", "keyevent", "3")
    time.sleep(1)
    sh("cmd", "voiceinteraction", "show")
    before = brain().get("pieces", 0)
    time.sleep(3)
    # The screen reader can't look inside this window, so: it's up, and the words are being asked for. overlay.png has them.
    check("VoiceInteractionSession" in sh("dumpsys", "window", "windows"), "he opens over another app")
    shot("overlay")
    check(brain().get("pieces", 0) > before, "and follows what they say there too")
    sh("input", "keyevent", "4")
    launch()
    check(scroll_to("Manage places"), "Settings reaches Manage places")
    scroll_to("Open his apps")  # just below
    if not see("is ready", 0):  # it looks when it's opened; with a newer release out the button is "Update"
        box = see("Check for updates")
        if check(box, "Settings reaches Check for updates"):
            tap(box)
    # A release that comes out just then turns the button into "Update" under the finger, and Android asks about installing it.
    offered = "want to update this app"
    check(see("up to date", 15) or see("Couldn't reach GitHub", 0) or see("is ready", 0) or see(offered, 0),
          "checking for updates says what it found, right there")
    shot("update")
    if see(offered, 0):
        sh("input", "keyevent", "4")

    # His Spotify sign-in. Spotify's own page isn't opened here: these are the answers the browser brings back from it.
    check(scroll_to("Renew") and see("Signed in until 4 January", 1), "Settings says how long his Spotify sign-in lasts")
    for answer, words in (("code=c0de&state=smoke", "Signed in until Tuesday 29 June"), ("code=c0de&state=stray", "out of date"),
                          ("error=access_denied&state=smoke", "wasn't approved")):
        sh("am", "start", "-a", "android.intent.action.VIEW", "-c", "android.intent.category.BROWSABLE", "-d", f"'crumpet://spotify?{answer}'", PACKAGE)
        time.sleep(2)
        check(scroll_to(words), f"back from Spotify's page: {words}")
    check(brain().get("spotify") == ["c0de", "stray"], "the brain gets what Spotify's page gave, and a no never leaves the phone")
    shot("spotify")

    box = scroll_to("Open his apps")
    if check(box, "Settings reaches his web apps"):
        tap(box)
        check(see("Can't reach"), "his web apps say so when they can't connect")
        shot("apps")

    # What another app, or a stale notification, could throw at it.
    launch("-f", "0x20000000", "--es", "crumpet.route", "nonsense")  # single top: to the open app, or it's ignored
    time.sleep(1.5)
    check(process() == first, "a made-up screen name doesn't crash it")
    first = process()

    # Turned round, and back from the background.
    sh("settings", "put", "system", "accelerometer_rotation", "0")
    sh("settings", "put", "system", "user_rotation", "1")
    time.sleep(2)
    sh("settings", "put", "system", "user_rotation", "0")
    sh("input", "keyevent", "3")
    time.sleep(1)
    launch()
    check(see("Calendar"), "it survives being turned round and coming back")
    check(first and process() == first, "it never crashed or restarted")

    # From cold: still paired, still knows the conversation.
    sh("am", "force-stop", PACKAGE)
    before = len(brain()["tokens"])
    launch()
    check(see("The garden plan" if brain()["offered"] else "free till lunch"), "it opens again from cold, on his latest message")
    for _ in range(20):
        if len(brain()["tokens"]) > before:
            break
        time.sleep(.5)
    check(len(brain()["tokens"]) > before, "it reconnects by itself")


def pull(box, far):
    x, y = (box[0] + box[2]) // 2, str((box[1] + box[3]) // 2)
    sh("input", "swipe", str(x), y, str(x + far), y, "300")
    time.sleep(.8)


def everything(words):
    return [box for text, _, box in screen() if words.lower() in text.lower()]


def staged():
    return len(everything("Remove "))


def pick_photos(n):
    """Choose n in Android's own photo picker. How many are then waiting to be sent."""
    def there():  # newest first, each by when it was taken. Without the picker, Android shows its files instead
        return [b for text, _, b in screen() if text.startswith(("Photo taken", "Media taken", "garden"))]
    if not wait_for(lambda: len(there()) >= n, 20):
        shot("photos")
        return 0
    time.sleep(1.5)  # it ignores a touch that comes as it opens
    for box in there()[:n]:
        tap(box)
        time.sleep(.5)
    shot("photos")
    tap(next(b for text, _, b in screen() if re.fullmatch(r"(add|done|select|open)( \(\d+\))?", text, re.I)))
    wait_for(lambda: staged() == n, 8)
    return staged()


def send_files():
    """The + asks which kind, and several files go on one message."""
    tap(see("Add photos or files", 6))
    if not check(see("Photos", 4) and see("Files", 2), "the + offers photos or files"):
        return
    shot("attach")
    tap(see("Files", 2))
    if not see("garden.png", 10):  # "Recent" leaves some out on a slow machine (GitHub's, 2027-01-02): go to the folder itself
        shot("files-recent")
        if roots := see("Show roots", 3):
            tap(roots)
            tap(see("Downloads", 5) or roots)
    if not check(see("garden.png", 20), "Files opens Android's files"):
        return shot("files")
    time.sleep(1.5)
    box = see("garden.png")
    x, y = str((box[0] + box[2]) // 2), str((box[1] + box[3]) // 2)
    sh("input", "swipe", x, y, x, y, "900")  # held: now several can be chosen
    time.sleep(.8)
    tap(see("garden (1).png"))
    shot("files")
    tap(next(b for text, _, b in screen() if text.lower() in ("select", "open")))  # not "2 selected"
    if not check(wait_for(lambda: staged() == 2, 8), "two chosen files wait to be sent"):
        return
    tap([b for text, _, b in screen() if text.startswith("Remove ")][-1])
    check(wait_for(lambda: staged() == 1, 4), "one can be taken off again")
    shot("staged")
    tap(see("Send", 4))
    check(see("On it, with your picture.", 10) and len(brain()["attached"]["files"]) == 1, "and the other is sent, with no words needed")


# Each can go on a phone of its own, side by side on GitHub: a third of the time, and the same checks. They take about as long as each other.
PARTS = dict(chat=(chat,), inbox=(inbox, texts, work_calendar, lock_face), today=(alarms, today), settings=(set_up,))


def use_it(part):
    for step in PARTS[part] if part else [step for steps in PARTS.values() for step in steps]:
        before = process()
        step()
        if step not in (alarms, set_up):  # Android restarts it when the first takes a permission away; the second does worse, and looks for itself
            check(before and process() == before, f"it's still the same run of the app ({step.__name__})")


def answer_card():
    """What a card wants to be told is said in the chat, as a reply to the card, with a picture if they like."""
    def write(text):
        tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
        sh("input", "text", text)
        tap(see("Send", 4))
    tap(scroll_to("Needs changing"))
    if not check(see("About this card", 6) and see("Release Garden Planner?", 2), "a card's \"Needs changing\" opens the chat, replying to that card"):
        return
    check("mInputShown=true" in sh("dumpsys", "input_method"), "ready to type")
    shot("card-reply")
    write("hmm")
    check(see("Heard you: hmm") and see("About this card", 4), "if he can't use that, the next message is still for the card")
    check(wait_for(lambda: brain()["about"][-1]["card"] == "release-1" and brain()["about"][-1]["do"] == "change", 3), "he's told which card and which button")
    tap(see("Add photos", 4))
    if check(pick_photos(2) == 2, "two pictures can be picked to go with it"):
        check(see("About this card", 2), "and it's still about the card")
        shot("card-pictures")
        write("bigger")
        check(see("On it, with your 2 files.", 10), "the words and the pictures go together")
        got = brain().get("attached") or {}
        check(got.get("text") == "bigger" and [f[0][:6] for f in got["files"]] == ["image/"] * 2 and min(f[1] for f in got["files"]) > 50
              and json.loads(got.get("about", "{}")).get("card") == "release-1", "to that card")
        check(not see("About this card", 0) and see("Inbox card", 2), "then it's over, and the chat shows what it was about")
        check([b[1] for b in everything("Sent image")].count(everything("Sent image")[-1][1]) == 2, "with both pictures there to see")
        shot("card-replied")
    # Out of Android's list of files as well, or the next one of that name can't be saved.
    sh("content", "delete", "--uri", "content://media/external/downloads", "--where", "\"_display_name LIKE 'garden%'\"")
    check("garden" not in sh("ls", "/sdcard/Download"), "the check tidies up after itself")
    write("hello")
    check(see("Heard you: hello") and brain()["about"][-1] is None, "the message after that isn't about the card")
    keyboard_away()
    if card := see("Inbox card", 3):
        tap(card)
        check(see("Chatting on Discord", 5) or scroll_to("Chatting on Discord"), "a tap on it leads back to the Inbox")


def reply_to(words):
    """Pull one of his older messages to the right: the next message replies to it, and only the next."""
    keyboard_away()  # it pushes the older messages up under the status bar
    box = see(words)
    pull(box, 60)
    check(not see("Replying to", 0), "a nudge isn't a reply")
    pull(box, 500)
    if not check(see("Replying to Crumpet", 4), "pulling a message replies to it"):
        return
    shot("replying")
    for text in ("why%sthirty", "never%smind"):
        tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
        sh("input", "text", text)
        tap(see("Send", 4))
        see("Heard you: " + text.replace("%s", " "))
    first, second = brain()["about"][-2:]
    check(first and first["text"] == "Living room's at 30%." and first["mine"] is False and first["at"] > 0, "he's told which one")
    check(second is None and not see("Replying to", 0), "and the message after that isn't a reply")
    check(sum("30%" in text for text, *_ in screen()) >= 1, "the chat shows what it was a reply to")
    shot("replied")
    keyboard_away()
    if check(box := see("2 replies", 4), "the message it began with counts its replies"):
        tap(box)
        check(see("gone from the chat", 6) and see("Heard you: why thirty", 2), "a tap shows the whole of just that thread")
        check(not see("never mind", 0), "and nothing else")
        shot("thread")
        sh("input", "keyevent", "4")
        check(see("Heard you: never mind", 4), "and back is the chat")
    for text in ("slow%sone", "quick%sone"):
        tap([b for _, kind, b in screen() if kind.endswith("EditText")][-1])
        sh("input", "text", text)
        tap(see("Send", 4))
    see("Heard you: quick one")
    check(sum(text == "slow one" for text, *_ in screen()) == 2, "with two asked at once, his answer says which it's to")
    shot("quoted")


def main():
    shutil.rmtree(SHOTS, ignore_errors=True)
    SHOTS.mkdir()
    server = subprocess.Popen([sys.executable, str(HERE / "brain.py"), str(Path(args.apk).resolve())])
    try:
        adb("wait-for-device")
        # The app allows plain HTTP to the WireGuard address alone, so that address leads to the pretend brain (10.0.2.2 is this PC).
        adb("root")
        adb("wait-for-device")
        time.sleep(1)
        route = ("iptables", "-t", "nat", "-A", "OUTPUT", "-p", "tcp", "-d", TUNNEL, "-j", "DNAT", "--to-destination", "10.0.2.2")
        if said := sh(*route).strip():
            sys.exit(f"FAIL couldn't set up the virtual phone's network: {said}")
        adb("uninstall", PACKAGE)
        adb("logcat", "-c")
        install(args.over or args.apk)
        launch()
        check(see("Settings", 30), "it opens")
        pair()
        if args.over:
            before = len(brain()["tokens"])
            install(args.apk)
            check(wait_for(lambda: len(brain()["tokens"]) > before, 20), "it connects again after an update, without being opened")
            launch()
        tab("Today")
        use_it(args.part)
    except Exception as e:  # the script lost its way, which means the app wasn't where it should be
        check(False, f"the check got stuck: {type(e).__name__}: {e}")
    finally:
        server.terminate()
        crash = sh("run-as", PACKAGE, "cat", "files/last-crash.txt") if PACKAGE.endswith(".test") else ""
        if "Crumpet" in crash:
            print(crash[:3000])
        log = [line for line in adb("logcat", "-d", "-b", "crash").splitlines() if "crumpet" in line.lower()]
        if log:
            check(False, "the system logged a crash")
            print("\n".join(log[:30]))
    print(f"\n{len(problems)} problem(s)")
    for p in problems:
        print(" -", p)
    sys.exit(bool(problems))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--package", required=True)
    ap.add_argument("--over")
    ap.add_argument("--part", choices=PARTS, help="only these; without it, all of them one after another")
    ap.add_argument("--serial", default="")
    ap.add_argument("--adb", default="adb")
    args = ap.parse_args()
    PACKAGE, SERIAL, ADB = args.package, args.serial, args.adb
    main()
