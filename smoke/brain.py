"""A pretend Crumpet for the release check: made-up chat and calendar on port 8810, and a record of what the app did."""
import asyncio
import io
import json
import struct
import sys
import urllib.parse
import wave
import zlib
from datetime import date, timedelta

from aiohttp import web


def day(n, t=""):  # what was said is from yesterday: at 08:00 today it was still to come, before eight in the morning
    return (date.today() + timedelta(days=n)).isoformat() + t


EVENTS = [
    dict(uid="1", summary="Dentist", start=day(1, "T09:00:00"), end=day(1, "T09:30:00")),
    dict(uid="2", summary="Lunch with Joe", start=day(2, "T12:30:00"), end=day(2, "T13:30:00")),
    dict(uid="3", summary="Bins out", start=day(3), all_day=True, recurring=True),
]
HISTORY = [("user", "lights down a bit"), ("crumpet", "Living room's at 30%."),
           ("crumpet", "Morning. **Dentist** at nine, then you're free till lunch.")]
CARDS = [
    dict(id="mail-1", stamp="s1", title="Reply to Sam", who="sam@example.com", about="Friday", theirs="Are you about on Friday?",
         his="Friday works for me.", buttons=[dict(do="send", label="Send", main=True), dict(do="edit", label="Edit", input="Friday works for me."),
                                              dict(do="drop", label="Don't send")]),
    dict(id="note-1", stamp="s2", title="Remember this about Alex?", about="can't stand olives", why="may be a joke",
         buttons=[dict(do="quiet", label="Keep to yourself", main=True), dict(do="drop", label="Forget it")]),
    dict(id="release-1", stamp="s3", title="Release Garden Planner?", who="Test build 1, all checks passed", about="Show the beds",
         buttons=[dict(do="release", label="Release it", main=True), dict(do="live", label="Try it here"), dict(do="install", label="Try it first", app="77"),
                  dict(do="change", label="Needs changing", input="", hint="What should change?", chat=True)]),
    dict(id="hear-1", stamp="s4", title="What did you say here?", who="Friday, by voice", about="I heard it two ways.", sound=True,
         buttons=[dict(do="first", label="Water the lamp"), dict(do="second", label="Water the lawn"), dict(do="drop", label="Skip")]),
]
seen = {"tokens": [], "messages": [], "about": [], "pressed": [], "discord": True, "sound": 0, "ended": 0, "renamed": [], "offered": False}


phones, answers = [], {}
taken, swallowed, dropped = set(), set(), []


async def messages(request):
    """Ask the phone for everything it has kept, as the real one does every quarter of an hour."""
    n = f"m{len(answers)}"
    answers[n] = asyncio.get_running_loop().create_future()
    for ws in phones:
        if not ws.closed:
            await ws.send_json(dict(type="action", id=n, verb="messages", query="0"))
    return web.json_response(await asyncio.wait_for(answers[n], 4))


async def answer(request):
    if not answers[request.match_info["id"]].done():
        answers[request.match_info["id"]].set_result(await request.json())
    return web.json_response(dict(ok=True))


async def chat(request):
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    phones.append(ws)
    waiting = []
    seen["tokens"].append(request.query.get("token") or request.headers.get("Authorization", ""))
    await ws.send_json(dict(type="history", messages=[
        dict(role=r, text=t, source="app", ts=day(-1, "T08:00:00"), row=(1, 1, 2, 3, 3)[n], thread=0) for n, (r, t) in enumerate(HISTORY + dropped)]))
    async for msg in ws:
        frame = json.loads(msg.data)
        if frame["type"] in ("phone", "alarm", "ringing"):
            seen.setdefault(frame["type"], []).append(frame)
        if frame["type"] == "action_ack" and frame["id"] in answers:
            answers[frame["id"]].set_result(frame.get("waiting") or frame["ok"])
        if frame.get("text"):
            again = frame["id"] in taken
            if frame["text"].startswith("drop") and not again and frame["id"] not in swallowed:  # the connection dies as it's sent
                swallowed.add(frame["id"])
                if frame["text"] == "drop after":  # it got here, but the phone never hears so
                    taken.add(frame["id"])
                    seen["messages"].append(frame["text"])
                    dropped.extend([("user", frame["text"]), ("crumpet", "Got that one.")])
                break
            await ws.send_json(dict(type="received", id=frame["id"], again=again))
            if again:
                continue
            taken.add(frame["id"])
            seen["messages"].append(frame["text"])
            seen["about"].append(frame.get("about"))
            if frame["text"].startswith("privately"):
                await ws.send_json(dict(type="private", seconds=600))
            waiting.append(frame)
            if frame["text"] == "slow one":  # he's still on it when the next comes
                continue
            for x in waiting:
                about = x.get("about") or {}
                more = dict(still=dict(text=about["text"], card=about["card"], do=about["do"])) if about.get("card") and x["text"] == "hmm" else {}  # he couldn't use that
                await ws.send_json(dict(type="reply", text="Heard you: " + x["text"], to=x["id"], row=100 + len(seen["about"]), thread=1 if about and not about.get("card") else 0, **more))
            waiting.clear()
            if frame["text"] == "talk":  # as if by voice: it shows up while it's happening
                await ws.send_json(dict(type="live", id="t1", source="app-voice", user="is it raining"))
                await ws.send_json(dict(type="live", id="t1", source="app-voice", reply="Only a drizzle."))
                await asyncio.sleep(9)
                await ws.send_json(dict(type="exchange", id="t1", source="app-voice", user="is it raining", reply="Only a drizzle. Take a coat."))
    return ws


async def thread(_):
    said = [("user", HISTORY[0][1], 1), ("crumpet", HISTORY[1][1], 1), ("user", "gone from the chat", 50), ("user", "why thirty", 102), ("crumpet", "Heard you: why thirty", 102)]
    return web.json_response(dict(messages=[dict(role=r, text=t, source="app", ts=day(-1, "T08:00:00"), row=n, thread=1) for r, t, n in said]))


async def do(request):
    """Have the phone do something, and say whether it says it did (null: it never said)."""
    n = f"d{len(answers)}"
    answers[n] = asyncio.get_running_loop().create_future()
    q = request.query
    for ws in phones:
        if not ws.closed:
            await ws.send_json(dict(type="action", id=n, verb=q["verb"], query=q.get("query", ""), control=q.get("control", "")))
    try:
        return web.json_response(await asyncio.wait_for(answers[n], 9))
    except asyncio.TimeoutError:
        return web.json_response(None)  # it didn't say


async def contacts(request):
    """Whose number goes with a name, or (verb=chats) which chats can be answered."""
    n = f"c{len(answers)}"
    answers[n] = asyncio.get_running_loop().create_future()
    for ws in phones:
        if not ws.closed:
            await ws.send_json(dict(type="action", id=n, verb=request.query.get("verb", "contacts"), query=request.query.get("name", "")))
    return web.json_response(await asyncio.wait_for(answers[n], 6))


async def calendar(_):
    return web.json_response(dict(ok=True, days=60, events=EVENTS))


def inbox(said="", **more):
    return web.json_response(dict(said=said, items=CARDS, **more, switches=[
        dict(id="discord", label="Chatting on Discord", on=seen["discord"], about="Off, he answers nobody there.")]))


async def press(request):
    card = next(c for c in CARDS if c["id"] == request.match_info["id"])
    said = await request.json()
    if said["stamp"] != card["stamp"]:
        return web.Response(status=400)
    seen["pressed"].append([card["id"], said["do"], said["words"]])
    if said["do"] == "live":
        return inbox("Opening it.", open=LIVE)
    CARDS.remove(card)
    return inbox("Sent to Sam.")


LIVE = "/live/smoke-key-0123456789"
PAGE = """<!doctype html><meta name=viewport content="width=device-width"><body style="color:#fff;font-size:24px"><p id=p>A phone on the PC</p>
<button onclick="app.close()">Close</button><script>phoneBack = () => { p.textContent = "Went back in the app"; return true }</script>"""


async def sound(request):
    """A card's recording: a third of a second of a tone."""
    seen["played"] = request.headers.get("X-Crumpet-Token") is not None
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setparams((1, 2, 16000, 0, "NONE", ""))
        w.writeframes(b"".join(struct.pack("<h", 3000 if n // 20 % 2 else -3000) for n in range(5000)))
    return web.Response(body=out.getvalue(), content_type="audio/wav")


async def live(request):
    return web.Response(text=PAGE, content_type="text/html") if request.path == LIVE else web.Response(status=404)


async def offer(_):
    """Send the phone a picture, as he does with a chart or an app's screens."""
    seen["offered"] = True
    for ws in phones:
        if not ws.closed:
            await ws.send_json(dict(type="file", id="pic-1", name="garden.png", mime="image/png", caption="The garden plan"))
    return web.json_response(True)


def png(w=40, h=80):
    """A picture to send: the top half one colour and the bottom another."""
    def part(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = b"".join(b"\0" + (b"\xd0\x30\x30" if y < h // 2 else b"\x30\x30\xd0") * w for y in range(h))
    return b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + part(b"IDAT", zlib.compress(rows)) + part(b"IEND", b"")


async def picture(_):
    return web.Response(body=png(), content_type="image/png")


async def an_app(request):
    """The app an Inbox card offers: whatever check.py was told to use."""
    if request.headers.get("X-Crumpet-Token") is None or request.match_info["file"] != "77" or len(sys.argv) < 2:
        return web.Response(status=404)
    return web.FileResponse(sys.argv[1])


async def spotify(request):
    if request.method == "GET":
        return web.json_response(dict(about="Signed in until 4 January.", page="https://accounts.spotify.com/authorize?state=smoke"))
    said = await request.json()
    seen["spotify"] = [said["code"], said["state"]]
    return web.json_response(dict(said="Signed in until Tuesday 29 June.") if said["state"] == "smoke" else dict(said="That page was out of date. Try again."),
                             status=200 if said["state"] == "smoke" else 422)


async def flip(request):
    seen["discord"] = (await request.json())["on"]
    return inbox()


SAID = [dict(who="You", at=0.5, text="Shall we dig the garden on Saturday?"), dict(who="Speaker 1", at=4.2, text="Fine, I'll bring a spade.")]


async def transcripts(request):
    if request.method == "POST":
        return web.json_response(dict(id="talk-0001"))
    done = dict(id="talk-0001", started=day(0, "T10:00:00"), state="done", minutes=1.2, people=2, about="About digging the garden.")
    return web.json_response(dict(transcripts=[done] if seen["ended"] else []))


async def transcript(_):
    return web.json_response(dict(id="talk-0001", started=day(0, "T10:00:00"), minutes=1.2, people=2, summary="About digging the garden.", lines=SAID))


async def transcript_act(request):
    act = request.match_info["act"]
    if act == "sound":
        if request.query["at"] == str(seen["sound"]):
            seen["sound"] += len(await request.read()) // 2
        return web.json_response(dict(size=seen["sound"], stop=False))
    if act == "end":
        seen["ended"] += 1
    if act == "rename":
        new = await request.json()
        seen["renamed"].append([new["old"], new["new"]])
        SAID[1]["who"] = new["new"]
    return web.json_response(dict(ok=True))


NOTES = [dict(id=1, stamp="n1", text="Grows tomatoes on the balcony.", place="recall", topics=["garden", "food"], day=day(0)),
         dict(id=2, stamp="n2", text="Can't stand olives.", place="always", topics=["food"], day=day(0)),
         dict(id=3, stamp="n3", text="Learning the banjo.", place="recall", topics=["music"], day=day(0)),
         dict(id=1000000004, stamp="n4", text="On Messenger: Captain in Band Practice; Sam Bananas in Quiz Night.", place="people", topics=["Sam"], day=day(0),
              buttons=[dict(do="who", label="That's someone else", hint="Who is it?"), dict(do="forget", label="Forget")])]
def sheet(name, *bubbles, up=""):
    return dict(name=name, up=up, width=1000, height=1000, topics=list(bubbles), lines=[dict(a=0, b=1, weight=1)] if len(bubbles) > 1 else [])


def bubble(name, x, y, *holds):
    many = sum(1 for n in NOTES if set(n["topics"]) & set(holds or [name]))
    return dict(name=name, x=x, y=y, r=90, group=0, notes=many, opens=bool(holds), holds=list(holds or [name]))


gone = []


def memory(said="", **more):
    return web.json_response(dict(
        said=said, notes=NOTES, sheets=[
            sheet("", bubble("Home", 300, 300, "food", "garden"), bubble("music", 700, 700)),
            sheet("Home", bubble("food", 300, 500), bubble("garden", 700, 500))],
        links=[dict(a=1, b=2, why="Both about dinner")] if len(NOTES) == 4 else [],
        places=[dict(id="always", label="Always knows", about="In every conversation."), dict(id="recall", label="Can recall", about="When it matters."),
                dict(id="people", label="From chats", about="Who's who.", movable=False)], **more))


async def remember(request):
    act = await request.json()
    seen.setdefault("remembered", []).append([request.match_info["id"], act["do"], act["value"]])
    if act["do"] == "undo":
        NOTES.append(gone.pop())
        return memory("It's back.")
    note = next(n for n in NOTES if str(n["id"]) == request.match_info["id"])
    if note["stamp"] != act["stamp"]:
        return web.Response(status=400)
    if act["do"] == "who":
        note["topics"] = [act["value"]]
        return memory(f"Got it, that's {act['value']}.")
    if act["do"] == "forget":
        gone.append(note)
        NOTES.remove(note)
        return memory("He won't use that any more.", undo=note["id"])
    note["place" if act["do"] == "place" else "text"] = act["value"]
    return memory("Moved." if act["do"] == "place" else "Changed.")


async def ear(request):
    """The words so far, a few more each time; it only says they've finished to someone who didn't tap."""
    seen["heard"] = seen.get("heard", 0) + 1 if request.query["at"] != "0" else 1
    seen["pieces"] = seen.get("pieces", 0) + 1
    await request.read()
    words = "put the kettle on and tell me when it has boiled".split()[:seen["heard"] // 2]
    over = seen["heard"] > 40 and "dictated" not in request.query
    return web.json_response(dict(verdict="done" if over else "more", words=" ".join(words)))


async def voice(request):
    await request.read()
    seen["spoken_about"] = json.loads(urllib.parse.unquote(request.headers.get("X-Crumpet-About", "null")))
    await asyncio.sleep(2)  # thinking
    return web.json_response(dict(ok=True, heard="put the kettle on", reply="On it.", end_conversation=True))


async def busy(request):
    seen.setdefault("busy", []).append(await request.json())
    return web.json_response(dict(ok=True))


async def attach(request):
    got = dict(files=[])
    async for part in await request.multipart():
        if part.name == "file":
            got["files"].append([part.headers.get("Content-Type", ""), len(await part.read())])
        else:
            got[part.name] = await part.text()
    seen["attached"] = got
    n = len(got["files"])
    return web.json_response(dict(ok=True, reply=f"On it, with your {'picture' if n == 1 else f'{n} files'}."))


async def everything_else(_):
    return web.json_response(dict(ok=True))


def app():
    a = web.Application()
    a.router.add_get("/chat", chat)
    a.router.add_get("/thread/{id}", thread)
    a.router.add_get("/calendar", calendar)
    a.router.add_post("/calendar/busy", busy)
    a.router.add_get("/transcripts", transcripts)
    a.router.add_post("/transcripts", transcripts)
    a.router.add_get("/transcripts/{id}", transcript)
    a.router.add_post("/transcripts/{id}/{act}", transcript_act)
    a.router.add_get("/admin/inbox", lambda _: asyncio.sleep(0, inbox()))
    a.router.add_post("/admin/inbox/{id}", press)
    a.router.add_get("/admin/inbox/hear-1/sound", sound)
    a.router.add_get("/admin/app/{file}", an_app)
    a.router.add_post("/admin/switch/{id}", flip)
    a.router.add_get("/live/{key}", live)
    a.router.add_get("/offer", offer)
    a.router.add_get("/file/{id}", picture)
    a.router.add_get("/admin/spotify", spotify)
    a.router.add_post("/admin/spotify", spotify)
    a.router.add_get("/admin/memory", lambda _: asyncio.sleep(0, memory()))
    a.router.add_post("/admin/memory/{id}", remember)
    a.router.add_post("/voice/ear/{id}", ear)
    a.router.add_post("/voice", voice)
    a.router.add_post("/attach", attach)
    a.router.add_get("/messages", messages)
    a.router.add_get("/contacts", contacts)
    a.router.add_get("/do", do)
    a.router.add_post("/notifications/{id}", answer)
    a.router.add_get("/seen", lambda _: web.json_response(seen))
    a.router.add_route("*", "/{rest:.*}", everything_else)
    return a


if __name__ == "__main__":
    web.run_app(app(), host="127.0.0.1", port=8810, print=None)
