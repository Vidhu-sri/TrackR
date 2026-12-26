"""Keeps a public demo link from draining the Sarvam credits.

Every paid Sarvam call is counted in one place (sarvam.client), whichever route or background job made it:
- a daily cap for the whole server, kept on disk so a process restart doesn't reset it;
- a budget per visitor, so one browser can't use up everyone's day.
When either runs out, features fall back exactly as if Sarvam were down, and nothing the user entered is lost.

The daily count lasts as long as the disk does. Hosts with a temporary disk clear it on a redeploy or restart, so the only
hard ceiling there is the credit balance of the Sarvam account behind the key.
"""
import os
import sqlite3
import threading
import time
from collections import defaultdict, deque
from contextvars import ContextVar

from . import config

DAILY = int(os.environ.get("TRACKR_DAILY_AI_CALLS", "3000"))
PER_VISITOR = int(os.environ.get("TRACKR_AI_CALLS_PER_10_MIN", "120"))
WINDOW_S = 600

visitor: ContextVar[str | None] = ContextVar("visitor", default=None)  # set for each request in main.py
_lock = threading.Lock()
_calls: dict[str, deque] = defaultdict(deque)


def _visitor_ok(who: str) -> bool:
    now = time.monotonic()
    if len(_calls) > 5000:
        for k in [k for k, q in _calls.items() if not q or q[-1] < now - WINDOW_S]:
            del _calls[k]
    q = _calls[who]
    while q and q[0] < now - WINDOW_S:
        q.popleft()
    if len(q) >= PER_VISITOR:
        return False
    q.append(now)
    return True


def _day_ok() -> bool:
    # Its own file: a payment job can hold the main database's write lock while it calls Sarvam.
    day = int(time.time() + 19800) // 86400  # IST
    con = sqlite3.connect(str(config.DB_PATH) + ".usage", timeout=10)
    try:
        with con:
            con.execute("CREATE TABLE IF NOT EXISTS usage(day INTEGER PRIMARY KEY, calls INTEGER NOT NULL)")
            con.execute("INSERT OR IGNORE INTO usage VALUES (?, 0)", (day,))
            return con.execute("UPDATE usage SET calls=calls+1 WHERE day=? AND calls<?", (day, DAILY)).rowcount == 1
    finally:
        con.close()


def refusal() -> str | None:
    """Counts one paid call. Returns why it may not go ahead, or None."""
    with _lock:
        who = visitor.get()
        if who and not _visitor_ok(who):
            return "That's a lot of AI requests. Try again in a few minutes, or carry on by hand."
        if not _day_ok():
            return "Today's demo limit for AI calls is used up. You can carry on by hand."
    return None
