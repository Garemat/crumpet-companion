"""A pretend Crumpet for the release check: made-up chat and calendar on port 8810, and a record of what the app did."""
import json
from datetime import date, timedelta

from aiohttp import web


def day(n, t=""):
    return (date.today() + timedelta(days=n)).isoformat() + t


EVENTS = [
    dict(uid="1", summary="Dentist", start=day(1, "T09:00:00"), end=day(1, "T09:30:00")),
    dict(uid="2", summary="Lunch with Joe", start=day(2, "T12:30:00"), end=day(2, "T13:30:00")),
    dict(uid="3", summary="Bins out", start=day(3), all_day=True, recurring=True),
]
HISTORY = [("user", "lights down a bit"), ("crumpet", "Living room's at 30%."),
           ("crumpet", "Morning. **Dentist** at nine, then you're free till lunch.")]
seen = {"tokens": [], "messages": []}


async def chat(request):
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    seen["tokens"].append(request.query.get("token") or request.headers.get("Authorization", ""))
    await ws.send_json(dict(type="history", messages=[
        dict(role=r, text=t, source="app", ts=day(0, "T08:00:00")) for r, t in HISTORY]))
    async for msg in ws:
        frame = json.loads(msg.data)
        if frame.get("text"):
            seen["messages"].append(frame["text"])
            await ws.send_json(dict(type="reply", text="Heard you: " + frame["text"]))
    return ws


async def calendar(_):
    return web.json_response(dict(ok=True, days=60, events=EVENTS))


async def everything_else(_):
    return web.json_response(dict(ok=True))


def app():
    a = web.Application()
    a.router.add_get("/chat", chat)
    a.router.add_get("/calendar", calendar)
    a.router.add_get("/seen", lambda _: web.json_response(seen))
    a.router.add_route("*", "/{rest:.*}", everything_else)
    return a


if __name__ == "__main__":
    web.run_app(app(), host="127.0.0.1", port=8810, print=None)
