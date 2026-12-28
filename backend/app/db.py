"""SQLite storage. All money is integer paise; all times are epoch milliseconds.

Every row that holds personal data carries `device` (sha256 of the phone's token),
so all reads and deletes are scoped to one token.
"""
import hashlib
import sqlite3
import time
from contextlib import contextmanager

from . import config

SCHEMA = """
CREATE TABLE IF NOT EXISTS devices (
    device TEXT PRIMARY KEY,               -- sha256(token)
    created_ms INTEGER NOT NULL,
    lang TEXT NOT NULL DEFAULT 'en',       -- a key of langs.LANGS
    monthly_target INTEGER,                -- paise, NULL = not set
    nudges_on INTEGER NOT NULL DEFAULT 1,
    notify_on INTEGER NOT NULL DEFAULT 1,
    is_demo INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS category_targets (
    device TEXT NOT NULL,
    category TEXT NOT NULL,
    target INTEGER NOT NULL,               -- paise per month
    PRIMARY KEY (device, category)
);
CREATE TABLE IF NOT EXISTS payments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device TEXT NOT NULL,
    amount INTEGER NOT NULL,               -- paise that count as your spending
    paid_total INTEGER,                    -- what you really paid, once a split made `amount` your share only
    merchant TEXT NOT NULL,                -- display name or UPI ID
    upi_id TEXT,
    ref_no TEXT,                           -- bank reference, used for de-duplication
    paid_ms INTEGER NOT NULL,
    category TEXT,
    category_prob REAL,
    needs_review INTEGER NOT NULL DEFAULT 0,
    is_online INTEGER,                     -- 1 online, 0 in person, NULL unknown
    impulse REAL,                          -- 0..4 expected level from Prism
    lat REAL, lon REAL,
    place TEXT,
    source TEXT NOT NULL DEFAULT 'sms',    -- sms | manual | demo
    created_ms INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS payments_ref ON payments(device, ref_no) WHERE ref_no IS NOT NULL;
CREATE INDEX IF NOT EXISTS payments_time ON payments(device, paid_ms);
CREATE TABLE IF NOT EXISTS merchant_labels (
    device TEXT NOT NULL,
    merchant_key TEXT NOT NULL,
    category TEXT NOT NULL,
    PRIMARY KEY (device, merchant_key)
);
CREATE TABLE IF NOT EXISTS nudges (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device TEXT NOT NULL,
    moment TEXT NOT NULL,
    line TEXT NOT NULL,
    strength TEXT NOT NULL,                -- gentle | strong
    source TEXT NOT NULL,                  -- ai | backup
    facts_json TEXT NOT NULL,
    created_ms INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS nudge_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device TEXT NOT NULL,
    line TEXT NOT NULL,
    moment TEXT,
    app TEXT,
    action TEXT NOT NULL,                  -- shown | continue | not_today
    saved INTEGER NOT NULL DEFAULT 0,      -- paise, estimated for not_today
    created_ms INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS alerts (
    device TEXT NOT NULL,
    month TEXT NOT NULL,                   -- YYYY-MM
    level INTEGER NOT NULL,                -- 80 | 100
    created_ms INTEGER NOT NULL,
    PRIMARY KEY (device, month, level)
);
CREATE TABLE IF NOT EXISTS bills (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device TEXT NOT NULL,
    status TEXT NOT NULL,                  -- processing | ready | failed
    job_id TEXT,
    merchant TEXT,
    bill_date TEXT,
    discount INTEGER NOT NULL DEFAULT 0,
    delivery_fee INTEGER NOT NULL DEFAULT 0,
    other_fees INTEGER NOT NULL DEFAULT 0,
    food_tax INTEGER NOT NULL DEFAULT 0,
    alcohol_tax INTEGER NOT NULL DEFAULT 0,
    tip INTEGER NOT NULL DEFAULT 0,
    grand_total INTEGER,
    doubtful_json TEXT NOT NULL DEFAULT '[]',
    payment_id INTEGER,
    error TEXT,
    created_ms INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS bill_items (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    bill_id INTEGER NOT NULL,
    device TEXT NOT NULL,
    name TEXT NOT NULL,
    qty REAL NOT NULL DEFAULT 1,
    line_total INTEGER NOT NULL,           -- paise
    label TEXT,                            -- veg | nonveg | alcohol | shared
    label_prob REAL
);
CREATE TABLE IF NOT EXISTS splits (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    bill_id INTEGER NOT NULL,
    device TEXT NOT NULL,
    people_json TEXT NOT NULL,
    result_json TEXT NOT NULL,
    created_ms INTEGER NOT NULL
);
"""

PERSONAL_TABLES = ["category_targets", "payments", "merchant_labels", "nudges", "nudge_events",
                   "alerts", "bills", "bill_items", "splits", "devices"]


def now_ms():
    return int(time.time() * 1000)


def device_id(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def connect():
    config.DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    con = sqlite3.connect(config.DB_PATH)
    con.row_factory = sqlite3.Row
    con.execute("PRAGMA foreign_keys = ON")
    return con


@contextmanager
def tx():
    con = connect()
    try:
        yield con
        con.commit()
    finally:
        con.close()


def init():
    with tx() as con:
        con.executescript(SCHEMA)
        if "paid_total" not in [r["name"] for r in con.execute("PRAGMA table_info(payments)")]:
            con.execute("ALTER TABLE payments ADD COLUMN paid_total INTEGER")


def ensure_device(con, device: str, is_demo=False):
    con.execute("INSERT OR IGNORE INTO devices(device, created_ms, is_demo) VALUES (?,?,?)",
                (device, now_ms(), int(is_demo)))
    return dict(con.execute("SELECT * FROM devices WHERE device=?", (device,)).fetchone())


def delete_device(con, device: str):
    for t in PERSONAL_TABLES:
        con.execute(f"DELETE FROM {t} WHERE device=?", (device,))
