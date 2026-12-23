"""Realistic made-up data for the "Try the demo" button: about 2.5 months of a Bengaluru professional's UPI
payments, labelled already so the demo opens instantly. Each visitor gets a private copy under a new token.
"""
import random
from datetime import datetime, timedelta

from . import db
from .money import IST, days_in_month, month_start, to_ms

# name, category, online, (min, max) rupees, impulse, place, lat, lon
ONLINE = {
    "Zomato": ("food_delivery", 1, (240, 640), 3.1),
    "Swiggy": ("food_delivery", 1, (220, 560), 3.0),
    "Blinkit": ("groceries", 1, (140, 720), 2.2),
    "Amazon": ("shopping", 1, (450, 2400), 2.4),
    "Uber": ("transport", 1, (120, 380), 1.3),
    "BookMyShow": ("entertainment", 1, (380, 760), 2.6),
}
PLACES = [
    ("Sri Sagar Darshini", "dining_out", (70, 190), 1.6, "HSR Layout Sector 2", 12.9116, 77.6389),
    ("Lakshmi Fruit Stall", "groceries", (60, 220), 0.8, "HSR Layout Sector 2", 12.9109, 77.6398),
    ("Brew Theory Cafe", "dining_out", (240, 460), 2.4, "Koramangala 5th Block", 12.9346, 77.6200),
    ("Fresh Basket Supermarket", "groceries", (420, 1900), 1.2, "HSR Layout Sector 1", 12.9121, 77.6446),
    ("Wellness Pharmacy", "health", (150, 900), 0.6, "HSR Layout Sector 2", 12.9135, 77.6410),
    ("Indian Oil Fuel Station", "transport", (500, 900), 0.5, "Agara", 12.9227, 77.6448),
    ("Copper Lantern Kitchen & Bar", "dining_out", (1200, 2600), 2.8, "Indiranagar", 12.9719, 77.6412),
]
FIXED = [  # (day of month, merchant, category, rupees)
    (3, "BESCOM", "bills", 1460),
    (5, "Airtel Prepaid", "bills", 349),
    (8, "Netflix", "bills", 649),
    (2, "Rent - Prakash N", "bills", 0),  # skipped: rent paid by bank transfer, not UPI
]


def _ms(d: datetime) -> int:
    return to_ms(d)


def seed(con, device: str, now: datetime | None = None):
    rnd = random.Random(7)
    now = (now or datetime.now(IST)).astimezone(IST)
    start = month_start(month_start(now) - timedelta(days=40))  # 1st of the month two months back
    rows = []

    def add(when, merchant, cat, online, rupees_amt, impulse, place=None, lat=None, lon=None, upi=None,
            needs_review=0, prob=0.96, ref=True):
        if when > now:
            return
        rows.append(dict(device=device, amount=int(rupees_amt * 100), merchant=merchant, upi_id=upi,
                         ref_no=(f"D{rnd.randrange(10**11, 10**12)}" if ref else None), paid_ms=_ms(when),
                         category=cat, category_prob=prob, needs_review=needs_review, is_online=online,
                         impulse=impulse, lat=lat, lon=lon, place=place, source="demo", created_ms=_ms(when)))

    day = start
    while day.date() <= now.date():
        wd = day.weekday()
        # Food delivery: more on weekends and late evenings.
        for _ in range(rnd.choice([0, 0, 1, 1] if wd < 4 else [0, 1, 1, 2])):
            app = rnd.choice(["Zomato", "Zomato", "Swiggy"])
            cat, onl, (lo, hi), imp = ONLINE[app]
            hour = rnd.choice([13, 20, 21, 21, 22, 23, 0])
            t = day.replace(hour=hour, minute=rnd.randrange(60)) + (timedelta(days=1) if hour == 0 else timedelta())
            add(t, app, cat, onl, rnd.randrange(lo, hi), imp + (0.6 if hour in (23, 0) else 0))
        if rnd.random() < 0.3:
            cat, onl, (lo, hi), imp = ONLINE["Blinkit"]
            add(day.replace(hour=rnd.choice([8, 19, 22]), minute=rnd.randrange(60)), "Blinkit", cat, onl,
                rnd.randrange(lo, hi), imp)
        if wd < 5 and rnd.random() < 0.55:
            cat, onl, (lo, hi), imp = ONLINE["Uber"]
            add(day.replace(hour=9, minute=rnd.randrange(10, 50)), "Uber", cat, onl, rnd.randrange(lo, hi), imp)
        if rnd.random() < 0.6:
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[0]
            add(day.replace(hour=8, minute=rnd.randrange(60)), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if rnd.random() < 0.25:
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[1]
            add(day.replace(hour=18, minute=rnd.randrange(60)), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if wd < 5 and rnd.random() < 0.3:
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[2]
            add(day.replace(hour=16, minute=rnd.randrange(60)), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if wd == 6:
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[3]
            add(day.replace(hour=11, minute=rnd.randrange(60)), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if rnd.random() < 0.06:
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[4]
            add(day.replace(hour=19, minute=rnd.randrange(60)), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if day.day in (6, 19):
            n, cat, (lo, hi), imp, place, lat, lon = PLACES[5]
            add(day.replace(hour=10, minute=5), n, cat, 0, rnd.randrange(lo, hi), imp, place, lat, lon)
        if rnd.random() < 0.05:
            cat, onl, (lo, hi), imp = ONLINE["Amazon"]
            add(day.replace(hour=14, minute=rnd.randrange(60)), "Amazon", cat, onl, rnd.randrange(lo, hi), imp)
        if day.day == 14:
            cat, onl, (lo, hi), imp = ONLINE["BookMyShow"]
            add(day.replace(hour=12, minute=30), "BookMyShow", cat, onl, rnd.randrange(lo, hi), imp)
        for dom, merchant, cat, amt in FIXED:
            if day.day == dom and amt:
                add(day.replace(hour=10, minute=0), merchant, cat, 1, amt, 0.2)
        # Old SMS from before TrackR was installed have no location: in person, unmapped.
        if day.day in (9, 23):
            add(day.replace(hour=13, minute=10), "Auto - Manjunath K", "transport", 0, rnd.randrange(60, 140), 0.8)
        if day.day == 12:
            add(day.replace(hour=20, minute=0), "Rohit S", "transfers", 0, rnd.choice([500, 800, 1200]), 1.0)
        day += timedelta(days=1)

    # The dinner on the sample bill: yesterday 21:52 at Copper Lantern, ₹2,845.
    y = (now - timedelta(days=1)).replace(hour=21, minute=52, second=0, microsecond=0)
    n, cat, _r, imp, place, lat, lon = PLACES[6]
    add(y, n, cat, 0, 2845, imp, place, lat, lon, upi="copperlantern@okhdfc")
    # Two payments Prism wasn't sure about, to show the one-tap question.
    add(now - timedelta(days=2, hours=3), "q827364@ybl", "other", 0, 340, 1.5, upi="q827364@ybl",
        needs_review=1, prob=0.41)
    add(now - timedelta(days=4, hours=6), "MANJUNATHA STORES", "groceries", 0, 265, 1.1, needs_review=1, prob=0.62)

    con.executemany("""INSERT INTO payments(device, amount, merchant, upi_id, ref_no, paid_ms, category, category_prob,
        needs_review, is_online, impulse, lat, lon, place, source, created_ms) VALUES (:device,:amount,:merchant,:upi_id,
        :ref_no,:paid_ms,:category,:category_prob,:needs_review,:is_online,:impulse,:lat,:lon,:place,:source,
        :created_ms)""", rows)

    # Targets set from the demo's own pace, so on any date the demo sits just past the 80% alert and the
    # forecast shows a small overshoot: the story TrackR is built for.
    ms_now, dim = to_ms(month_start(now)), days_in_month(now)
    mtd = sum(r["amount"] for r in rows if r["paid_ms"] >= ms_now)
    food = sum(r["amount"] for r in rows if r["paid_ms"] >= ms_now and r["category"] == "food_delivery")
    pace = lambda x: x * dim // max(now.day, 1)
    target = max(20000_00, round(max(mtd / 0.82, pace(mtd) * 0.95) / 1000_00) * 1000_00)
    food_target = max(2000_00, round(max(food / 0.85, pace(food) * 0.9) / 500_00) * 500_00)
    con.execute("UPDATE devices SET monthly_target=?, is_demo=1 WHERE device=?", (target, device))
    con.execute("INSERT OR REPLACE INTO category_targets(device, category, target) VALUES (?,?,?)",
                (device, "food_delivery", food_target))
    # A few earlier nudge taps, so "saved from Not today" has history.
    ms = to_ms(month_start(now))
    for i, (action, saved) in enumerate([("not_today", 41000), ("continue", 0), ("not_today", 36500),
                                         ("not_today", 29000), ("continue", 0)]):
        con.execute("INSERT INTO nudge_events(device, line, moment, app, action, saved, created_ms) "
                    "VALUES (?,?,?,?,?,?,?)", (device, f"demo line {i}", "order_again", "zomato", action, saved,
                                               min(ms + (i + 1) * 3 * 86400000, db.now_ms())))
    return len(rows)
