"""Launch waitlist: emails in their own SQLite file, apart from demo data.

If the host's disk is wiped on every deploy, sign-ups are refused instead of being quietly lost.
"""
import csv
import io
import logging
import re
import secrets
import sqlite3
import threading
import time
from collections import defaultdict, deque

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from fastapi.security import HTTPBasic, HTTPBasicCredentials
from pydantic import BaseModel, Field

from . import config

log = logging.getLogger("trackr.waitlist")
router = APIRouter()
basic = HTTPBasic(realm="TrackR waitlist")

# Starts with a letter or digit, so an exported address can never run as a spreadsheet formula.
EMAIL = re.compile(r"[A-Za-z0-9][A-Za-z0-9._%+\-]{0,63}@(?:[A-Za-z0-9](?:[A-Za-z0-9\-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,24}")
TRIES, WINDOW_S = 10, 600
_tries: dict[str, deque] = defaultdict(deque)
_lock = threading.Lock()


def _allow(key: str) -> bool:
    now = time.monotonic()
    with _lock:
        if len(_tries) > 5000:
            for k in [k for k, q in _tries.items() if not q or q[-1] < now - WINDOW_S]:
                del _tries[k]
        q = _tries[key]
        while q and q[0] < now - WINDOW_S:
            q.popleft()
        if len(q) >= TRIES:
            return False
        q.append(now)
        return True


def _who(req: Request) -> str:
    return req.client.host if req.client else "?"


def _run(sql: str, args=()):
    con = sqlite3.connect(config.WAITLIST_DB, timeout=10)
    try:
        with con:
            con.execute("CREATE TABLE IF NOT EXISTS waitlist(email TEXT PRIMARY KEY, joined TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)")
            return con.execute(sql, args).fetchall()
    finally:
        con.close()


class Join(BaseModel):
    email: str = Field(max_length=254)
    website: str = Field(default="", max_length=200)  # hidden from people; bots fill it in


@router.post("/api/waitlist")
def join(j: Join, req: Request):
    email = j.email.strip().lower()
    if not _allow("join " + _who(req)):
        raise HTTPException(429, "Too many tries. Wait a few minutes.")
    if j.website:
        return {"ok": True}
    if not EMAIL.fullmatch(email):
        raise HTTPException(422, "Enter a full email address.")
    if not config.WAITLIST_SAFE:
        log.error("Waitlist sign-up refused: attach a volume, or the emails would be lost on the next deploy")
        raise HTTPException(503, "Sign-ups aren't open yet.")
    try:
        _run("INSERT OR IGNORE INTO waitlist(email) VALUES (?)", (email,))
    except sqlite3.Error as e:
        log.error("Waitlist can't be saved (%s). On Railway, set RAILWAY_RUN_UID=0 so the app can write to the volume.", e)
        raise HTTPException(503, "Sign-ups aren't open yet.")
    return {"ok": True}  # the same answer for a repeat, so nobody can check who signed up


@router.get("/waitlist.csv")
def export(req: Request, cred: HTTPBasicCredentials = Depends(basic)):
    if not config.ADMIN_PASSWORD:
        raise HTTPException(404)
    if not secrets.compare_digest(cred.password.encode(), config.ADMIN_PASSWORD.encode()):
        if not _allow("admin " + _who(req)):
            raise HTTPException(429, "Too many tries. Wait a few minutes.")
        raise HTTPException(401, "Wrong password", headers={"WWW-Authenticate": 'Basic realm="TrackR waitlist"'})
    out = io.StringIO()
    w = csv.writer(out)
    w.writerow(["email", "joined_utc"])
    w.writerows(_run("SELECT email, joined FROM waitlist ORDER BY joined, email"))
    return Response(out.getvalue(), media_type="text/csv", headers={"Cache-Control": "no-store"})
