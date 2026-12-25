"""Read-only spending queries, all scoped to one device. Code does the maths here, never a model."""
from datetime import datetime, timedelta
from statistics import median

from . import money
from .money import IST, to_ms, to_ist

FOOD_APPS = {"zomato", "swiggy"}


def period_range(period: str, now: datetime, start: str | None = None, end: str | None = None):
    """Returns (start_ms, end_ms_exclusive, label)."""
    now = now.astimezone(IST)
    if period == "this_week":
        s = money.week_start(now)
        return to_ms(s), to_ms(s + timedelta(days=7)), "this week"
    if period == "last_week":
        s = money.week_start(now) - timedelta(days=7)
        return to_ms(s), to_ms(s + timedelta(days=7)), "last week"
    if period == "last_month":
        e = money.month_start(now)
        s = money.month_start(e - timedelta(days=1))
        return to_ms(s), to_ms(e), s.strftime("%B %Y")
    if period == "custom" and start and end:
        s = datetime.fromisoformat(start).replace(tzinfo=IST)
        e = datetime.fromisoformat(end).replace(tzinfo=IST) + timedelta(days=1)
        return to_ms(s), to_ms(e), f"{start} to {end}"
    if period == "last_30_days":
        return to_ms(now - timedelta(days=30)), to_ms(now) + 1, "last 30 days"
    s = money.month_start(now)
    return to_ms(s), to_ms(money.next_month_start(now)), "this month"


def payments(con, device, start_ms, end_ms, category=None, merchant=None, limit=None):
    q = "SELECT * FROM payments WHERE device=? AND paid_ms>=? AND paid_ms<?"
    args = [device, start_ms, end_ms]
    if category:
        q += " AND category=?"
        args.append(category)
    if merchant:
        q += " AND LOWER(merchant) LIKE ?"
        args.append(f"%{merchant.lower()}%")
    q += " ORDER BY paid_ms DESC"
    if limit:
        q += " LIMIT ?"
        args.append(int(limit))
    return [dict(r) for r in con.execute(q, args)]


def total(con, device, start_ms, end_ms, category=None):
    q = "SELECT COALESCE(SUM(amount),0), COUNT(*) FROM payments WHERE device=? AND paid_ms>=? AND paid_ms<?"
    args = [device, start_ms, end_ms]
    if category:
        q += " AND category=?"
        args.append(category)
    s, c = con.execute(q, args).fetchone()
    return int(s), int(c)


def by_category(con, device, start_ms, end_ms):
    rows = con.execute("""SELECT COALESCE(category,'other') c, SUM(amount) s, COUNT(*) n FROM payments
                          WHERE device=? AND paid_ms>=? AND paid_ms<? GROUP BY c ORDER BY s DESC""",
                       (device, start_ms, end_ms))
    return [{"category": r["c"], "amount": int(r["s"]), "count": r["n"]} for r in rows]


def top_merchants(con, device, start_ms, end_ms, n=5):
    rows = con.execute("""SELECT merchant, SUM(amount) s, COUNT(*) c FROM payments
                          WHERE device=? AND paid_ms>=? AND paid_ms<? GROUP BY LOWER(merchant)
                          ORDER BY s DESC LIMIT ?""", (device, start_ms, end_ms, n))
    return [{"merchant": r["merchant"], "amount": int(r["s"]), "count": r["c"]} for r in rows]


def impulse(con, device, start_ms, end_ms):
    s, c = con.execute("""SELECT COALESCE(SUM(amount),0), COUNT(*) FROM payments WHERE device=? AND paid_ms>=?
                          AND paid_ms<? AND impulse>=2.5""", (device, start_ms, end_ms)).fetchone()
    return {"amount": int(s), "count": int(c)}


def saved_not_today(con, device, start_ms=0):
    s, c = con.execute("""SELECT COALESCE(SUM(saved),0), COUNT(*) FROM nudge_events WHERE device=?
                          AND action='not_today' AND created_ms>=?""", (device, start_ms)).fetchone()
    return {"amount": int(s), "count": int(c)}


def monthly_totals(con, device, now, months=3):
    """Totals of the last `months` full months before this one."""
    out = []
    e = money.month_start(now)
    for _ in range(months):
        s = money.month_start(e - timedelta(days=1))
        t, _c = total(con, device, to_ms(s), to_ms(e))
        out.append(t)
        e = s
    return out


def category_targets(con, device):
    return {r["category"]: r["target"] for r in
            con.execute("SELECT category, target FROM category_targets WHERE device=?", (device,))}


def dashboard(con, device, now):
    dev = dict(con.execute("SELECT * FROM devices WHERE device=?", (device,)).fetchone())
    ms, me, _ = period_range("this_month", now)
    spent, count = total(con, device, ms, me)
    status = money.target_status(dev["monthly_target"], spent, now)
    cats = by_category(con, device, ms, me)
    ctargets = category_targets(con, device)
    cat_status = []
    for cat, tgt in ctargets.items():
        cs = next((c["amount"] for c in cats if c["category"] == cat), 0)
        st = money.target_status(tgt, cs, now)
        cat_status.append({"category": cat, **st})
    suggestion = None
    if not dev["monthly_target"]:
        suggestion = money.suggest_target(monthly_totals(con, device, now))
    review = [dict(r) for r in con.execute(
        "SELECT * FROM payments WHERE device=? AND needs_review=1 ORDER BY paid_ms DESC LIMIT 5", (device,))]
    return {
        "settings": {"lang": dev["lang"], "nudges_on": bool(dev["nudges_on"]), "notify_on": bool(dev["notify_on"]),
                     "is_demo": bool(dev["is_demo"])},
        "month": now.astimezone(IST).strftime("%B %Y"),
        "count": count,
        "status": status,
        "category_targets": cat_status,
        "suggested_target": suggestion,
        "categories": cats,
        "top_merchants": top_merchants(con, device, ms, me),
        "impulse": impulse(con, device, ms, me),
        "saved": saved_not_today(con, device, ms),
        "needs_review": review,
    }


# ---------- nudge facts ----------

def _app_kind(merchant: str) -> str | None:
    m = merchant.lower()
    if any(a in m for a in FOOD_APPS):
        return "food"
    if "blinkit" in m or "zepto" in m or "instamart" in m:
        return "grocery"
    return None


def nudge_facts(con, device, now) -> dict:
    """Numbers the nudge lines may use. Every one is computed here."""
    now = now.astimezone(IST)
    dev = dict(con.execute("SELECT * FROM devices WHERE device=?", (device,)).fetchone())
    ws = to_ms(money.week_start(now))
    nms = to_ms(now) + 1
    since60 = to_ms(now - timedelta(days=60))
    food = payments(con, device, since60, nms, category="food_delivery")
    groceries = payments(con, device, since60, nms, category="groceries")
    food_week = [p for p in food if p["paid_ms"] >= ws]

    ctargets = category_targets(con, device)
    ms, me, _ = period_range("this_month", now)
    if ctargets.get("food_delivery"):
        tgt = ctargets["food_delivery"]
        spent_m, _ = total(con, device, ms, me, "food_delivery")
        spent_w, _ = total(con, device, ws, nms, "food_delivery")
        scope = "food delivery"
    else:
        tgt = dev["monthly_target"]
        spent_m, _ = total(con, device, ms, me)
        spent_w, _ = total(con, device, ws, nms)
        scope = "all spending"
    st = money.target_status(tgt, spent_m, now)

    usual = None
    if food:
        mins = [to_ist(p["paid_ms"]).hour * 60 + to_ist(p["paid_ms"]).minute for p in food]
        usual = int(median(mins))
    avg_food = sum(p["amount"] for p in food) // len(food) if food else 0
    avg_groc = sum(p["amount"] for p in groceries) // len(groceries) if groceries else 0
    streak = None
    if food:
        streak = (now.date() - to_ist(food[0]["paid_ms"]).date()).days
    last_bill = con.execute("SELECT merchant, grand_total FROM bills WHERE device=? AND status='ready' "
                            "ORDER BY created_ms DESC LIMIT 1", (device,)).fetchone()
    near = bool(tgt) and ((st["pct"] or 0) >= 80 or (st["left_till_sunday"] or 0) < 2 * max(avg_food, 1))
    # UPI apps get a budget line against the whole monthly target, not the food one.
    all_m, _ = total(con, device, ms, me)
    all_w, _ = total(con, device, ws, nms)
    st_all = money.target_status(dev["monthly_target"], all_m, now)
    return {
        "scope": scope,
        "spent_week": spent_w,
        "left_till_sunday": st["left_till_sunday"],
        "weekly_limit": st["weekly_limit"],
        "month_target": tgt,
        "month_spent": spent_m,
        "orders_week": len(food_week),
        "next_order": len(food_week) + 1,
        "streak_days": streak,
        "usual_minute": usual,
        "avg_food_order": avg_food,
        "avg_grocery_order": avg_groc,
        "last_grocery": groceries[0]["amount"] if groceries else None,
        "last_bill": ({"merchant": last_bill["merchant"], "total": last_bill["grand_total"]} if last_bill else None),
        "near_limit": near,
        "pay_spent_week": all_w,
        "pay_left_till_sunday": st_all["left_till_sunday"],
        "pay_near_limit": bool(st_all["target"]) and (st_all["pct"] or 0) >= 80,
    }
