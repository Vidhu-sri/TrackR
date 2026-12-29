"""TrackR backend: FastAPI + SQLite. Holds the Sarvam key and makes every Sarvam call.

Run: uvicorn app.main:app --port 8000   (from backend/)
"""
import hashlib
import html
import json
import logging
import re
import secrets
from datetime import datetime, timedelta

from fastapi import BackgroundTasks, Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.concurrency import run_in_threadpool
from fastapi.middleware.gzip import GZipMiddleware
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from . import bills, chat, config, db, demo, labels, langs, limits, mapreport, money, nudges, sarvam, stats, tryit, voice, waitlist
from .money import IST, rupees, to_ist
from .samplebill import build as build_sample_bill

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s %(message)s")
log = logging.getLogger("trackr")

app = FastAPI(title="TrackR", docs_url=None, redoc_url=None)
app.add_middleware(GZipMiddleware, minimum_size=1024)
app.include_router(waitlist.router)
app.include_router(tryit.router)
db.init()


def now():
    return datetime.now(IST)


# ---------- access: one random token per phone or demo visitor ----------

def device(x_trackr_token: str = Header(default="")) -> str:
    if len(x_trackr_token) < 32 or len(x_trackr_token) > 128 or not re.fullmatch(r"[A-Za-z0-9_\-]+", x_trackr_token):
        raise HTTPException(401, "Missing or invalid TrackR token")
    dev = db.device_id(x_trackr_token)
    with db.tx() as con:
        db.ensure_device(con, dev)
    return dev


@app.exception_handler(sarvam.SarvamError)
def sarvam_error(_req, exc):
    return JSONResponse(status_code=503, content={"detail": str(exc), "sarvam_failed": True})


@app.middleware("http")
async def remember_visitor(req: Request, call_next):
    """Every Sarvam call made for this request, background jobs included, counts towards this visitor's budget."""
    limits.visitor.set(req.client.host if req.client else "?")
    return await call_next(req)


@app.get("/health")
def health():
    return {"ok": True, "ai": bool(config.SARVAM_API_KEY)}


@app.post("/api/demo")
def start_demo():
    token = secrets.token_urlsafe(32)
    dev = db.device_id(token)
    with db.tx() as con:
        db.ensure_device(con, dev, is_demo=True)
        n = demo.seed(con, dev, now())
    return {"token": token, "payments": n}


@app.delete("/api/me")
def delete_me(dev: str = Depends(device)):
    with db.tx() as con:
        db.delete_device(con, dev)
    return {"deleted": True}


# ---------- dashboard, settings, targets ----------

def new_alerts(con, dev, t) -> list[int]:
    """80% and 100% alerts, each once per month."""
    d = con.execute("SELECT monthly_target FROM devices WHERE device=?", (dev,)).fetchone()
    s, e, _ = stats.period_range("this_month", t)
    spent, _c = stats.total(con, dev, s, e)
    month = t.strftime("%Y-%m")
    out = []
    for lvl in money.alert_levels(d["monthly_target"], spent):
        cur = con.execute("INSERT OR IGNORE INTO alerts(device, month, level, created_ms) VALUES (?,?,?,?)",
                          (dev, month, lvl, db.now_ms()))
        if cur.rowcount:
            out.append(lvl)
    return out


@app.get("/api/dashboard")
def dashboard(dev: str = Depends(device)):
    t = now()
    with db.tx() as con:
        fresh = new_alerts(con, dev, t)
        d = stats.dashboard(con, dev, t)
        d["alerts"] = [r[0] for r in con.execute("SELECT level FROM alerts WHERE device=? AND month=? ORDER BY level",
                                                 (dev, t.strftime("%Y-%m")))]
        d["new_alerts"] = fresh
    d["category_names"] = labels.CATEGORY_NAMES
    return d


class Settings(BaseModel):
    lang: str | None = Field(default=None, pattern=langs.PATTERN)
    nudges_on: bool | None = None
    notify_on: bool | None = None


@app.put("/api/settings")
def put_settings(s: Settings, dev: str = Depends(device)):
    with db.tx() as con:
        for k, v in s.model_dump(exclude_none=True).items():
            con.execute(f"UPDATE devices SET {k}=? WHERE device=?", (int(v) if isinstance(v, bool) else v, dev))
    return {"ok": True}


class Target(BaseModel):
    monthly: float | None = Field(default=None, ge=0, le=10_000_000)
    categories: dict[str, float | None] = {}


@app.put("/api/target")
def put_target(t: Target, dev: str = Depends(device)):
    with db.tx() as con:
        con.execute("UPDATE devices SET monthly_target=? WHERE device=?",
                    (int(round(t.monthly * 100)) if t.monthly else None, dev))
        for cat, v in t.categories.items():
            if cat not in labels.CATEGORIES:
                continue
            if v:
                con.execute("INSERT OR REPLACE INTO category_targets(device, category, target) VALUES (?,?,?)",
                            (dev, cat, int(round(v * 100))))
            else:
                con.execute("DELETE FROM category_targets WHERE device=? AND category=?", (dev, cat))
    return {"ok": True}


# ---------- payments ----------

class PaymentIn(BaseModel):
    amount_paise: int = Field(gt=0, lt=10_000_000_00)
    merchant: str = Field(min_length=1, max_length=120)
    upi_id: str | None = Field(default=None, max_length=120)
    ref_no: str | None = Field(default=None, max_length=40)
    paid_ms: int
    lat: float | None = Field(default=None, ge=-90, le=90)
    lon: float | None = Field(default=None, ge=-180, le=180)
    place: str | None = Field(default=None, max_length=120)
    is_online: bool | None = None
    category: str | None = None
    repeat: bool = False  # typed or spoken payments only: the user said it's a second, separate payment


class PaymentsIn(BaseModel):
    payments: list[PaymentIn] = Field(max_length=500)
    source: str = Field(default="sms", pattern="^(sms|manual)$")


def is_duplicate(con, dev, p: PaymentIn) -> bool:
    if p.ref_no:
        return con.execute("SELECT 1 FROM payments WHERE device=? AND ref_no=?", (dev, p.ref_no)).fetchone() is not None
    # No reference number: same amount and merchant within 2 minutes is the same payment.
    return con.execute("SELECT 1 FROM payments WHERE device=? AND COALESCE(paid_total, amount)=? AND LOWER(merchant)=LOWER(?) "
                       "AND ABS(paid_ms-?)<120000", (dev, p.amount_paise, p.merchant, p.paid_ms)).fetchone() is not None


def label_and_store(dev: str, ids: list[int]):
    """Prism labels for new payments. On failure the payment stays unlabelled and is queued for one tap."""
    with db.tx() as con:
        for pid in ids:
            p = dict(con.execute("SELECT * FROM payments WHERE id=? AND device=?", (pid, dev)).fetchone())
            key = labels.merchant_key(p["merchant"], p["upi_id"])
            remembered = con.execute("SELECT category FROM merchant_labels WHERE device=? AND merchant_key=?",
                                     (dev, key)).fetchone()
            remembered = remembered[0] if remembered else p["category"]
            try:
                lab = labels.label_payment(p, remembered)
            except sarvam.SarvamError:
                if not remembered:
                    con.execute("UPDATE payments SET category='other', needs_review=1 WHERE id=?", (pid,))
                continue
            online = p["is_online"] if p["is_online"] is not None else lab["is_online"]
            con.execute("""UPDATE payments SET category=?, category_prob=?, needs_review=?, is_online=?, impulse=?,
                           lat=CASE WHEN ?=1 THEN NULL ELSE lat END, lon=CASE WHEN ?=1 THEN NULL ELSE lon END
                           WHERE id=?""",
                        (lab["category"], lab["category_prob"], lab["needs_review"], online, lab["impulse"],
                         online, online, pid))


def refresh_nudges(dev: str):
    """After a payment: 105B writes lines, Prism picks. Stored so the phone can cache the pack."""
    t = now()
    with db.tx() as con:
        d = con.execute("SELECT lang, nudges_on FROM devices WHERE device=?", (dev,)).fetchone()
        if not d or not d["nudges_on"]:
            return
        f = stats.nudge_facts(con, dev, t)
        kinds = ["food"] + (["grocery"] if f["last_grocery"] else [])
        for kind in kinds:
            hour = (f["usual_minute"] // 60) if (kind == "food" and f["usual_minute"] is not None) else t.hour
            moment = nudges.pick_moment(f, kind, hour)
            n = nudges.generate(con, dev, f, moment, d["lang"], t)
            if n["line"]:
                con.execute("INSERT INTO nudges(device, moment, line, strength, source, facts_json, created_ms) "
                            "VALUES (?,?,?,?,?,?,?)", (dev, f"{kind}:{n['moment']}", n["line"], n["strength"],
                                                       n["source"], json.dumps(f), db.now_ms()))


@app.post("/api/payments")
def add_payments(body: PaymentsIn, bg: BackgroundTasks, dev: str = Depends(device)):
    added, dups = [], 0
    with db.tx() as con:
        for p in body.payments:
            if not (p.repeat and body.source == "manual") and is_duplicate(con, dev, p):
                dups += 1
                continue
            cat = p.category if p.category in labels.CATEGORIES else None
            if not cat:  # a label the user confirmed earlier for this merchant applies straight away
                r = con.execute("SELECT category FROM merchant_labels WHERE device=? AND merchant_key=?",
                                (dev, labels.merchant_key(p.merchant, p.upi_id))).fetchone()
                cat = r[0] if r else None
            online = None if p.is_online is None else int(p.is_online)
            cur = con.execute("""INSERT INTO payments(device, amount, merchant, upi_id, ref_no, paid_ms, lat, lon, place,
                is_online, category, source, created_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                              (dev, p.amount_paise, p.merchant.strip(), p.upi_id, p.ref_no, p.paid_ms,
                               p.lat, p.lon, p.place, online, cat, body.source, db.now_ms()))
            added.append(cur.lastrowid)
            if p.category in labels.CATEGORIES:
                con.execute("INSERT OR REPLACE INTO merchant_labels(device, merchant_key, category) VALUES (?,?,?)",
                            (dev, labels.merchant_key(p.merchant, p.upi_id), p.category))
        alerts = new_alerts(con, dev, now())
    if added:
        # Reply at once (the phone may be inside a short-lived SMS receiver); Prism labels the payments
        # and 105B writes fresh nudge lines in the background, then the phone fetches the new pack.
        bg.add_task(label_and_store, dev, added)
        bg.add_task(refresh_nudges, dev)
    with db.tx() as con:
        rows = [dict(r) for r in con.execute(
            f"SELECT * FROM payments WHERE id IN ({','.join('?' * len(added))})", added)] if added else []
    return {"added": len(added), "duplicates": dups, "alerts": alerts, "payments": rows}


@app.get("/api/payments")
def list_payments(period: str = "this_month", start: str | None = None, end: str | None = None,
                  category: str | None = None, dev: str = Depends(device)):
    s, e, label = stats.period_range(period, now(), start, end)
    with db.tx() as con:
        rows = stats.payments(con, dev, s, e, category)
    return {"label": label, "payments": rows}


class PaymentEdit(BaseModel):
    category: str | None = None
    place: str | None = Field(default=None, max_length=120)
    lat: float | None = Field(default=None, ge=-90, le=90)
    lon: float | None = Field(default=None, ge=-180, le=180)
    is_online: bool | None = None


@app.put("/api/payments/{pid}")
def edit_payment(pid: int, e: PaymentEdit, dev: str = Depends(device)):
    with db.tx() as con:
        p = con.execute("SELECT * FROM payments WHERE id=? AND device=?", (pid, dev)).fetchone()
        if not p:
            raise HTTPException(404, "Payment not found")
        if e.category:
            if e.category not in labels.CATEGORIES:
                raise HTTPException(400, "Unknown category")
            con.execute("UPDATE payments SET category=?, category_prob=1, needs_review=0 WHERE id=?", (e.category, pid))
            # Remember the answer for this merchant, and apply it to its other unconfirmed payments.
            key = labels.merchant_key(p["merchant"], p["upi_id"])
            con.execute("INSERT OR REPLACE INTO merchant_labels(device, merchant_key, category) VALUES (?,?,?)",
                        (dev, key, e.category))
            for q in con.execute("SELECT id, merchant, upi_id FROM payments WHERE device=? AND needs_review=1",
                                 (dev,)).fetchall():
                if labels.merchant_key(q["merchant"], q["upi_id"]) == key:
                    con.execute("UPDATE payments SET category=?, needs_review=0 WHERE id=?", (e.category, q["id"]))
        if e.place is not None or e.lat is not None:
            con.execute("UPDATE payments SET place=COALESCE(?, place), lat=COALESCE(?, lat), lon=COALESCE(?, lon) "
                        "WHERE id=?", (e.place, e.lat, e.lon, pid))
        if e.is_online is not None:
            con.execute("UPDATE payments SET is_online=? WHERE id=?", (int(e.is_online), pid))
        return dict(con.execute("SELECT * FROM payments WHERE id=?", (pid,)).fetchone())


# ---------- nudges ----------

def build_pack(con, dev, t):
    d = con.execute("SELECT lang, nudges_on, notify_on FROM devices WHERE device=?", (dev,)).fetchone()
    f = stats.nudge_facts(con, dev, t)
    ai = {}
    for kind in ("food", "grocery"):
        r = con.execute("SELECT * FROM nudges WHERE device=? AND moment LIKE ? ORDER BY id DESC LIMIT 1",
                        (dev, f"{kind}:%")).fetchone()
        if r:
            ai[kind] = {"moment": r["moment"].split(":", 1)[1], "line": r["line"], "strength": r["strength"],
                        "source": r["source"], "created_ms": r["created_ms"]}
    return {
        "generated_ms": db.now_ms(),
        "lang": d["lang"],
        "nudges_on": bool(d["nudges_on"]),
        "notify_on": bool(d["notify_on"]),
        "facts": f,
        "display": {"spent_week": f"₹{rupees(f['spent_week'])}",
                    "left_till_sunday": (f"₹{rupees(f['left_till_sunday'])}" if f["left_till_sunday"] is not None
                                         else None),
                    "scope": f["scope"]},
        "placeholders": nudges.placeholders(f),
        "ai": ai,
        "backup": nudges.BACKUP.get(d["lang"], nudges.BACKUP["en"]),
    }


@app.get("/api/nudge/pack")
def nudge_pack(dev: str = Depends(device)):
    with db.tx() as con:
        return build_pack(con, dev, now())


class NudgePreview(BaseModel):
    app: str = Field(default="zomato", pattern="^(zomato|swiggy|blinkit|gpay)$")
    hour: int | None = Field(default=None, ge=0, le=23)


@app.post("/api/nudge/preview")
def nudge_preview(body: NudgePreview, dev: str = Depends(device)):
    """Web preview: what the overlay would show if this app opened now. Generates a fresh AI line."""
    t = now()
    kind = "grocery" if body.app == "blinkit" else "food"
    hour = t.hour if body.hour is None else body.hour
    if body.app == "gpay":
        return budget_preview(dev, t)
    with db.tx() as con:
        d = con.execute("SELECT lang FROM devices WHERE device=?", (dev,)).fetchone()
        f = stats.nudge_facts(con, dev, t)
        f["now_minute"] = hour * 60 + (t.minute if body.hour is None else 40)  # preview "12:40 am"
        moment = nudges.pick_moment(f, kind, hour)
        n = nudges.generate(con, dev, f, moment, d["lang"], t)
        if not n["line"]:  # late-night backups need the clock, which the phone fills in
            tm = nudges.clock(f["now_minute"])
            n["line"] = nudges.localise(nudges.backup_lines(d["lang"], moment, f, tm)[0], d["lang"])
        con.execute("INSERT INTO nudges(device, moment, line, strength, source, facts_json, created_ms) "
                    "VALUES (?,?,?,?,?,?,?)", (dev, f"{kind}:{n['moment']}", n["line"], n["strength"], n["source"],
                                               json.dumps(f), db.now_ms()))
    return {**n, "spent_week": f"₹{rupees(f['spent_week'])}",
            "left_till_sunday": f"₹{rupees(f['left_till_sunday'])}" if f["left_till_sunday"] is not None else None,
            "scope": f["scope"]}


def budget_preview(dev, t):
    """UPI apps (Google Pay): a plain, handwritten budget line against the whole monthly target, as on the phone."""
    with db.tx() as con:
        d = con.execute("SELECT lang FROM devices WHERE device=?", (dev,)).fetchone()
        f = stats.nudge_facts(con, dev, t)
        recent = nudges.recent_lines(con, dev, t)
    vals = {"left": rupees(f["pay_left_till_sunday"]) if f["pay_left_till_sunday"] is not None else None,
            "spent": rupees(f["pay_spent_week"]) if f["pay_spent_week"] else None}
    lines = []
    for tpl in nudges.BACKUP.get(d["lang"], nudges.BACKUP["en"])["budget"]:
        keys = re.findall(r"\{(\w+)\}", tpl)
        if all(vals.get(k) for k in keys):
            lines.append(tpl.format(**{k: vals[k] for k in keys}))
    fresh = [s for s in lines if nudges.norm_line(s) not in recent] or lines
    line = fresh[0] if fresh else "Quick pause before you pay. Is this one needed?"
    return {"moment": "budget", "line": nudges.localise(line, d["lang"]),
            "strength": "strong" if f["pay_near_limit"] else "gentle", "source": "backup",
            "spent_week": f"₹{rupees(f['pay_spent_week'])}",
            "left_till_sunday": f"₹{rupees(f['pay_left_till_sunday'])}" if f["pay_left_till_sunday"] is not None else None,
            "scope": "all spending"}


class NudgeEvent(BaseModel):
    line: str = Field(max_length=300)
    moment: str | None = Field(default=None, max_length=40)
    app: str | None = Field(default=None, max_length=40)
    action: str = Field(pattern="^(shown|continue|not_today)$")


@app.post("/api/nudge/event")
def nudge_event(e: NudgeEvent, dev: str = Depends(device)):
    saved = 0
    with db.tx() as con:
        if e.action == "not_today" and e.moment != "budget":  # a UPI app: the amount skipped is unknown
            f = stats.nudge_facts(con, dev, now())
            saved = f["avg_grocery_order"] if (e.app or "").lower() == "blinkit" else f["avg_food_order"]
        con.execute("INSERT INTO nudge_events(device, line, moment, app, action, saved, created_ms) "
                    "VALUES (?,?,?,?,?,?,?)", (dev, e.line, e.moment, e.app, e.action, saved, db.now_ms()))
    return {"saved": saved}


# ---------- bills ----------

def _new_bill(dev, data: bytes, filename: str, ctype: str) -> dict:
    with db.tx() as con:
        cur = con.execute("INSERT INTO bills(device, status, created_ms) VALUES (?,?,?)", (dev, "processing", db.now_ms()))
        bid = cur.lastrowid
    try:
        job = sarvam.extract_start(data, filename, ctype, bills.SCHEMA)
    except sarvam.SarvamError as e:
        with db.tx() as con:
            con.execute("UPDATE bills SET status='failed', error=? WHERE id=?", (str(e), bid))
        return {"id": bid, "status": "failed", "error": str(e)}
    with db.tx() as con:
        con.execute("UPDATE bills SET job_id=? WHERE id=?", (job, bid))
    return {"id": bid, "status": "processing"}


@app.post("/api/bills")
async def upload_bill(file: UploadFile = File(...), dev: str = Depends(device)):
    ctype = (file.content_type or "").lower()
    name = file.filename or "bill"
    if ctype not in bills.ACCEPTED:
        ext = name.lower().rsplit(".", 1)[-1]
        ctype = {"pdf": "application/pdf", "png": "image/png", "jpg": "image/jpeg", "jpeg": "image/jpeg",
                 "webp": "image/webp"}.get(ext, "")
    if ctype not in bills.ACCEPTED:
        raise HTTPException(400, "Upload a PDF, photo or screenshot")
    data = await file.read()
    if len(data) > 20 * 1024 * 1024:
        raise HTTPException(400, "That file is over 20 MB")
    if ctype == "image/webp":  # Document AI takes PNG/JPEG/PDF; keep it simple and ask for another format
        raise HTTPException(400, "Please share the bill as a PDF, PNG or JPEG")
    return _new_bill(dev, data, name, "image/jpeg" if ctype == "image/jpg" else ctype)


@app.post("/api/bills/sample")
def sample_bill(dev: str = Depends(device)):
    d = (now() - timedelta(days=1)).date()
    return _new_bill(dev, build_sample_bill(d), "sample_bill.pdf", "application/pdf")


@app.get("/api/bills/sample.pdf")
def sample_pdf():
    from fastapi.responses import Response
    d = (now() - timedelta(days=1)).date()
    return Response(build_sample_bill(d), media_type="application/pdf",
                    headers={"Content-Disposition": "inline; filename=sample_bill.pdf"})


def _finish_bill(con, dev, b):
    status = sarvam.extract_status(b["job_id"])
    if status not in sarvam.TERMINAL:
        return status
    if status in ("failed", "rejected"):
        con.execute("UPDATE bills SET status='failed', error=? WHERE id=?",
                    ("Couldn't read this bill. Try a clearer photo, or enter it by hand.", b["id"]))
        return "failed"
    result, ann = sarvam.extract_results(b["job_id"])
    bill, items = bills.from_extract(result, ann)
    try:
        labs = bills.label_items(items)
    except sarvam.SarvamError:
        labs = [("shared", None)] * len(items)
    for it, (lab, prob) in zip(items, labs):
        con.execute("INSERT INTO bill_items(bill_id, device, name, qty, line_total, label, label_prob) "
                    "VALUES (?,?,?,?,?,?,?)", (b["id"], dev, it["name"], it["qty"], it["line_total"], lab, prob))
    chk = bills.check(bill, items)
    con.execute("""UPDATE bills SET status='ready', merchant=?, bill_date=?, discount=?, delivery_fee=?, other_fees=?,
                   food_tax=?, alcohol_tax=?, tip=?, grand_total=?, doubtful_json=? WHERE id=?""",
                (bill["merchant"], bill["bill_date"], bill["discount"], bill["delivery_fee"], bill["other_fees"],
                 bill["food_tax"], bill["alcohol_tax"], bill["tip"], bill["grand_total"], json.dumps(chk["doubtful"]),
                 b["id"]))
    return "ready"


@app.get("/api/bills/{bid}")
def get_bill(bid: int, dev: str = Depends(device)):
    with db.tx() as con:
        b = con.execute("SELECT * FROM bills WHERE id=? AND device=?", (bid, dev)).fetchone()
        if not b:
            raise HTTPException(404, "Bill not found")
        progress = None
        if b["status"] == "processing" and b["job_id"]:
            try:
                progress = _finish_bill(con, dev, dict(b))
            except sarvam.SarvamError as e:
                con.execute("UPDATE bills SET status='failed', error=? WHERE id=?", (str(e), bid))
        out = bills.load(con, dev, bid)
    out["progress"] = progress
    return out


@app.get("/api/bills")
def list_bills(dev: str = Depends(device)):
    with db.tx() as con:
        rows = con.execute("SELECT id, status, merchant, bill_date, grand_total, payment_id, created_ms FROM bills "
                           "WHERE device=? ORDER BY id DESC LIMIT 20", (dev,)).fetchall()
    return {"bills": [dict(r) for r in rows]}


class ItemIn(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    qty: float = 1
    line_total: int = Field(ge=0)  # paise
    label: str = Field(default="shared", pattern="^(veg|nonveg|alcohol|shared)$")


class BillEdit(BaseModel):
    merchant: str | None = Field(default=None, max_length=120)
    bill_date: str | None = Field(default=None, max_length=20)
    discount: int = Field(default=0, ge=0)
    delivery_fee: int = Field(default=0, ge=0)
    other_fees: int = Field(default=0, ge=0)
    food_tax: int = Field(default=0, ge=0)
    alcohol_tax: int = Field(default=0, ge=0)
    tip: int = Field(default=0, ge=0)
    grand_total: int = Field(gt=0)
    items: list[ItemIn] = Field(max_length=200)


def _save_bill(con, dev, bid, e: BillEdit):
    con.execute("DELETE FROM bill_items WHERE bill_id=? AND device=?", (bid, dev))
    for it in e.items:
        con.execute("INSERT INTO bill_items(bill_id, device, name, qty, line_total, label, label_prob) "
                    "VALUES (?,?,?,?,?,?,1)", (bid, dev, it.name, it.qty, it.line_total, it.label))
    chk = bills.check(e.model_dump(), [i.model_dump() for i in e.items])
    con.execute("""UPDATE bills SET status='ready', merchant=?, bill_date=?, discount=?, delivery_fee=?, other_fees=?,
                   food_tax=?, alcohol_tax=?, tip=?, grand_total=?, doubtful_json=?, error=NULL WHERE id=?""",
                (e.merchant, e.bill_date, e.discount, e.delivery_fee, e.other_fees, e.food_tax, e.alcohol_tax, e.tip,
                 e.grand_total, json.dumps(chk["doubtful"]), bid))
    bills.count_full(con, dev, bid)  # the bill changed, so an earlier split no longer holds
    con.execute("DELETE FROM splits WHERE bill_id=? AND device=?", (bid, dev))


@app.put("/api/bills/{bid}")
def edit_bill(bid: int, e: BillEdit, dev: str = Depends(device)):
    with db.tx() as con:
        if not con.execute("SELECT 1 FROM bills WHERE id=? AND device=?", (bid, dev)).fetchone():
            raise HTTPException(404, "Bill not found")
        _save_bill(con, dev, bid, e)
        return bills.load(con, dev, bid)


@app.post("/api/bills/manual")
def manual_bill(e: BillEdit, dev: str = Depends(device)):
    """When Document AI fails, the user types the bill in."""
    with db.tx() as con:
        bid = con.execute("INSERT INTO bills(device, status, created_ms) VALUES (?,?,?)",
                          (dev, "ready", db.now_ms())).lastrowid
        _save_bill(con, dev, bid, e)
        return bills.load(con, dev, bid)


class MatchIn(BaseModel):
    payment_id: int | None = None


@app.post("/api/bills/{bid}/match")
def match_bill(bid: int, m: MatchIn, dev: str = Depends(device)):
    with db.tx() as con:
        if m.payment_id and not con.execute("SELECT 1 FROM payments WHERE id=? AND device=?",
                                            (m.payment_id, dev)).fetchone():
            raise HTTPException(404, "Payment not found")
        bills.count_full(con, dev, bid)
        con.execute("UPDATE bills SET payment_id=? WHERE id=? AND device=?", (m.payment_id, bid, dev))
        counted = bills.count_my_share(con, dev, bid)
        return {**(bills.load(con, dev, bid) or {}), "counted": counted}


class Person(BaseModel):
    name: str = Field(min_length=1, max_length=40)
    nonveg: bool = True
    drinks: bool = False


class SplitIn(BaseModel):
    people: list[Person] = Field(min_length=1, max_length=30)


@app.post("/api/bills/{bid}/split")
def split(bid: int, body: SplitIn, dev: str = Depends(device)):
    from .split import split_bill, whatsapp_message
    with db.tx() as con:
        b = bills.load(con, dev, bid)
        if not b or b["status"] != "ready":
            raise HTTPException(400, "The bill isn't ready yet")
        people = [p.model_dump() for p in body.people]
        res = split_bill(people, b["items"], b)
        res["message"] = whatsapp_message(b["merchant"], res, rupees)
        con.execute("INSERT INTO splits(bill_id, device, people_json, result_json, created_ms) VALUES (?,?,?,?,?)",
                    (bid, dev, json.dumps(people), json.dumps(res), db.now_ms()))
        res["counted"] = bills.count_my_share(con, dev, bid)
    return res


class CountIn(BaseModel):
    mine: bool


@app.post("/api/bills/{bid}/count")
def count_bill(bid: int, body: CountIn, dev: str = Depends(device)):
    """Count only your share of a split payment, or all of it (when nobody is paying you back)."""
    with db.tx() as con:
        if body.mine:
            return {"counted": bills.count_my_share(con, dev, bid)}
        bills.count_full(con, dev, bid)
    return {"counted": None}


# ---------- chat ----------

class ChatIn(BaseModel):
    messages: list[dict] = Field(min_length=1, max_length=20)


@app.post("/api/chat")
def chat_endpoint(body: ChatIn, dev: str = Depends(device)):
    with db.tx() as con:
        return chat.answer(con, dev, now(), body.messages)


# ---------- voice and languages ----------

async def read_audio(file: UploadFile) -> bytes:
    data = await file.read(voice.MAX_AUDIO + 1)
    if len(data) > voice.MAX_AUDIO:
        raise HTTPException(400, "That recording is too long. Keep it under 28 seconds.")
    if data[:4] != b"RIFF" or data[8:12] != b"WAVE":
        raise HTTPException(400, "That recording couldn't be read. Try again.")
    return data


@app.post("/api/voice/ask")
async def voice_ask(file: UploadFile = File(...), dev: str = Depends(device)):
    """Saaras: a spoken question in any supported language, as text for the chat."""
    return await run_in_threadpool(voice.transcribe, await read_audio(file))


@app.post("/api/voice/people")
async def voice_people(file: UploadFile = File(...), current: str = Form(default="[]", max_length=5000),
                       dev: str = Depends(device)):
    """Saaras and 105B: who had what, spoken."""
    try:
        now_list = [Person(**p).model_dump() for p in json.loads(current)][:30]
    except (ValueError, TypeError):
        raise HTTPException(400, "Please check the list of people.")
    return await run_in_threadpool(voice.people, await read_audio(file), now_list)


@app.post("/api/voice/payment")
async def voice_payment(file: UploadFile = File(...), dev: str = Depends(device)):
    """Dictate: a draft cash payment. The page asks the user to confirm before saving it."""
    return await run_in_threadpool(voice.payment, await read_audio(file))


class SpeakIn(BaseModel):
    text: str = Field(min_length=1, max_length=3000)
    lang: str = Field(default="en", pattern=langs.PATTERN)


@app.post("/api/speak")
def speak(s: SpeakIn, dev: str = Depends(device)):
    return {"audio_b64": voice.speak(s.text, s.lang), "type": "audio/mpeg"}


class TranslateIn(BaseModel):
    text: str = Field(min_length=1, max_length=3000)
    lang: str = Field(pattern=langs.PATTERN)


@app.post("/api/translate")
def translate(t: TranslateIn, dev: str = Depends(device)):
    """The split message in a friend's language, with names and amounts untouched."""
    return {"text": voice.translate_message(t.text, t.lang)}


# ---------- should I buy this? ----------

class BuyIn(BaseModel):
    item: str = Field(min_length=1, max_length=120)
    price: float = Field(gt=0, le=10_000_000)


@app.post("/api/buy")
def should_buy(b: BuyIn, dev: str = Depends(device)):
    t = now()
    price = int(round(b.price * 100))
    with db.tx() as con:
        d = con.execute("SELECT monthly_target FROM devices WHERE device=?", (dev,)).fetchone()
        s, e, _ = stats.period_range("this_month", t)
        spent, _c = stats.total(con, dev, s, e)
    st = money.target_status(d["monthly_target"], spent, t)
    facts = {"item": b.item, "price": f"₹{rupees(price)}", "spent_this_month": f"₹{rupees(spent)}",
             "days_left_in_month": st["days_left"]}
    if st["target"]:
        facts.update(monthly_target=f"₹{rupees(st['target'])}", left_this_month=f"₹{rupees(st['remaining'])}",
                     safe_to_spend_per_day=f"₹{rupees(st['safe_per_day'])}",
                     price_as_percent_of_what_is_left=(f"{round(100 * price / st['remaining'])}%"
                                                       if st["remaining"] else "more than what is left"))
    return tryit.verdict(facts)


# ---------- spend map report ----------

@app.get("/api/report")
def report(period: str = "this_month", start: str | None = None, end: str | None = None,
           dev: str = Depends(device)):
    t = now()
    s, e, label = stats.period_range(period, t, start, end)
    with db.tx() as con:
        rows = stats.payments(con, dev, s, e)
        d = con.execute("SELECT monthly_target FROM devices WHERE device=?", (dev,)).fetchone()
    r = mapreport.report(rows)
    r["label"] = label
    tgt = d["monthly_target"]
    if tgt and period == "this_week":
        tgt = tgt * 7 // money.days_in_month(t)
    elif tgt and period == "custom":
        tgt = tgt * max(1, (e - s) // 86400000) // money.days_in_month(t)
    r["target"] = tgt
    r["category_names"] = labels.CATEGORY_NAMES
    return r


class SummaryIn(BaseModel):
    period: str = "this_month"
    start: str | None = None
    end: str | None = None


@app.post("/api/report/summary")
def report_summary(q: SummaryIn, dev: str = Depends(device)):
    r = report(q.period, q.start, q.end, dev)
    names = labels.CATEGORY_NAMES
    top_cat = r["pie_category"][0] if r["pie_category"] else None
    top_place = r["ranked_places"][0] if r["ranked_places"] else None
    facts = {"period": r["label"], "total spent": f"₹{rupees(r['total'])}",
             "spent online": f"₹{rupees(r['online'])}",
             "spent in person at places on the map": f"₹{rupees(r['mapped'])}",
             "spent in person with no location": f"₹{rupees(r['unmapped'])}"}
    if r["target"]:
        facts["target for the period"] = f"₹{rupees(r['target'])}"
    if top_cat:
        facts["biggest category"] = f"{names.get(top_cat['key'], 'Other')} ₹{rupees(top_cat['amount'])} ({top_cat['pct']}%)"
    if top_place:
        facts["top place"] = f"{top_place['name']} ₹{rupees(top_place['total'])}, {top_place['visits']} visits"
    fallback = f"You spent {facts['total spent']} {r['label']}" + (
        f", against a target of {facts['target for the period']}." if r["target"] else ".") + (
        f" {facts['biggest category']} was the biggest category." if top_cat else "")
    try:
        text = sarvam.chat_text(f"Facts: {json.dumps(facts, ensure_ascii=False)}\nWrite exactly two short sentences "
                                "summarising this spending report for the person who spent it (say 'you'). Use only "
                                "these numbers, copied exactly. Plain words, no field names, no advice lists, no maths.", max_tokens=700)
        allowed = set(re.findall(r"\d[\d,.]*", json.dumps(facts, ensure_ascii=False)))
        if any(n.rstrip(".,") not in {a.rstrip(".,") for a in allowed} for n in re.findall(r"\d[\d,.]*", text)):
            return {"summary": fallback, "source": "code"}
        return {"summary": text, "source": "ai"}
    except sarvam.SarvamError as e:
        return {"summary": fallback, "source": "code", "error": str(e)}


# ---------- launch page at /, browser features at /app, full dashboard on made-up data at /demo ----------

class Static(StaticFiles):
    """Browsers check for a newer copy each time (a cheap 304), so a deploy never leaves old styles behind."""

    def file_response(self, *a, **k):
        r = super().file_response(*a, **k)
        r.headers["Cache-Control"] = "no-cache"
        return r


def page(name: str) -> str:
    """A page whose scripts and styles carry a version, so copies cached before this deploy aren't used."""
    files = [p for d in (config.SITE_DIR, config.STATIC_DIR) for p in sorted(d.glob("*.*s"))]
    version = hashlib.sha256(b"".join(p.read_bytes() for p in files)).hexdigest()[:10]
    return (config.SITE_DIR / name).read_text(encoding="utf-8").replace("{{version}}", version)


@app.get("/", response_class=HTMLResponse)
def landing(req: Request):
    origin = html.escape(str(req.base_url).rstrip("/"), quote=True)  # link previews need full addresses
    return HTMLResponse(page("index.html").replace("{{origin}}", origin), headers={"Cache-Control": "no-cache"})


@app.get("/app")
@app.get("/try")
def try_page():
    return HTMLResponse(page("try.html"), headers={"Cache-Control": "no-cache"})


@app.get("/demo")
def index():
    return FileResponse(config.STATIC_DIR / "index.html", headers={"Cache-Control": "no-cache"})


app.mount("/static", Static(directory=config.STATIC_DIR), name="static")
app.mount("/site", Static(directory=config.SITE_DIR), name="site")
