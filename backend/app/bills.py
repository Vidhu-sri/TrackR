"""Bills with Sarvam Document AI Extract: schema, validation (parts must add up), matching to a payment,
and Prism item labels for the fair split."""
import json
from datetime import datetime, timedelta

from . import sarvam
from .money import IST, to_ms
from .split import my_share

_num = lambda d: {"type": "number", "description": d}
SCHEMA = {
    "type": "object",
    "properties": {
        "merchant": {"type": "string", "description": "Restaurant, shop or app name at the top of the bill"},
        "date": {"type": "string", "description": "Bill date as YYYY-MM-DD"},
        "items": {
            "type": "array",
            "description": "Every ordered item line, not totals, taxes or fees",
            "items": {"type": "object", "properties": {
                "name": {"type": "string", "description": "Item name"},
                "quantity": _num("Quantity, 1 if not shown"),
                "line_total": _num("Amount for this line in rupees (quantity times price)"),
            }},
        },
        "discount": _num("Total discount or offer in rupees, as a positive number; 0 if none"),
        "delivery_fee": _num("Delivery fee in rupees; 0 if none"),
        "other_fees": _num("Service charge, packaging, platform and other fees, summed; 0 if none"),
        "food_tax": _num("GST on food: CGST plus SGST plus IGST, summed; 0 if none"),
        "alcohol_tax": _num("VAT or tax on liquor or alcohol; 0 if none"),
        "tip": _num("Tip in rupees; 0 if none"),
        "grand_total": _num("Grand total payable in rupees"),
    },
}
MONEY_FIELDS = ["discount", "delivery_fee", "other_fees", "food_tax", "alcohol_tax", "tip", "grand_total"]
TOLERANCE = 100  # paise: allow a ₹1 round-off
ACCEPTED = {"application/pdf", "image/png", "image/jpeg", "image/jpg", "image/webp", "image/tiff"}


def paise(v) -> int:
    try:
        return int(round(float(str(v).replace(",", "").replace("₹", "").strip() or 0) * 100))
    except (TypeError, ValueError):
        return 0


def from_extract(result: dict, annotations: dict) -> tuple[dict, list[dict]]:
    bill = {"merchant": (result.get("merchant") or "").strip() or None, "bill_date": result.get("date")}
    for k in MONEY_FIELDS:
        bill[k] = paise(result.get(k)) if result.get(k) is not None else (None if k == "grand_total" else 0)
    items = []
    for it in result.get("items") or []:
        name = (it.get("name") or "").strip()
        if not name:
            continue
        try:
            qty = float(it.get("quantity") or 1)
        except (TypeError, ValueError):
            qty = 1.0
        items.append({"name": name, "qty": qty, "line_total": paise(it.get("line_total"))})
    low = [k for k, v in (annotations or {}).items()
           if isinstance(v, dict) and v.get("confidence") is not None and v["confidence"] < 0.85]
    bill["_low_confidence"] = low
    return bill, items


def check(bill: dict, items: list[dict]) -> dict:
    """Do the parts add up to the total? Returns the computed sum, the gap and doubtful fields."""
    items_sum = sum(i["line_total"] for i in items)
    g = lambda k: int(bill.get(k) or 0)
    computed = items_sum - g("discount") + g("delivery_fee") + g("other_fees") + g("food_tax") \
        + g("alcohol_tax") + g("tip")
    total = bill.get("grand_total")
    gap = None if total is None else total - computed
    doubtful = list(bill.get("_low_confidence") or [])
    if total is None:
        doubtful.append("grand_total")
    elif abs(gap) > TOLERANCE:
        # Highlight the fields most likely to be misread: the total, the items and any non-zero extras.
        doubtful += ["grand_total", "items"] + [k for k in MONEY_FIELDS[:-1] if g(k)]
    return {"items_sum": items_sum, "computed": computed, "gap": gap,
            "adds_up": gap is not None and abs(gap) <= TOLERANCE, "doubtful": sorted(set(doubtful))}


def bill_time_ms(bill_date: str | None) -> int | None:
    if not bill_date:
        return None
    for fmt in ("%Y-%m-%d", "%d/%m/%Y", "%d-%m-%Y", "%d/%m/%y"):
        try:
            return to_ms(datetime.strptime(bill_date.strip(), fmt).replace(hour=12, tzinfo=IST))
        except ValueError:
            continue
    return None


def match_candidates(con, device, total: int | None, bill_date: str | None, created_ms: int) -> list[dict]:
    """Payments with the same total (±₹1) within 3 days of the bill date, closest first."""
    if not total:
        return []
    t = bill_time_ms(bill_date) or created_ms
    window = int(timedelta(days=3).total_seconds() * 1000)
    rows = con.execute("""SELECT * FROM payments WHERE device=? AND ABS(COALESCE(paid_total, amount)-?)<=? AND paid_ms BETWEEN ? AND ?""",
                       (device, total, TOLERANCE, t - window, t + window)).fetchall()
    rows = sorted((dict(r) for r in rows), key=lambda p: (abs((p["paid_total"] or p["amount"]) - total), abs(p["paid_ms"] - t)))
    return rows[:3]


def count_full(con, device, bill_id: int):
    """The linked payment counts in full again."""
    con.execute("""UPDATE payments SET amount=paid_total, paid_total=NULL WHERE device=? AND paid_total IS NOT NULL
                   AND id=(SELECT payment_id FROM bills WHERE id=? AND device=?)""", (device, bill_id, device))


def count_my_share(con, device, bill_id: int) -> dict | None:
    """After a split, only your share of the linked payment counts as spending. Your friends' part isn't yours."""
    count_full(con, device, bill_id)
    p = con.execute("SELECT p.id, p.amount FROM payments p JOIN bills b ON b.payment_id=p.id WHERE b.id=? AND b.device=? "
                    "AND p.device=?", (bill_id, device, device)).fetchone()
    s = con.execute("SELECT result_json FROM splits WHERE bill_id=? AND device=? ORDER BY id DESC LIMIT 1",
                    (bill_id, device)).fetchone()
    if not p or not s:
        return None
    r = json.loads(s["result_json"])
    mine = my_share(r["shares"], p["amount"], r["grand_total"])
    if mine is None:
        return None
    con.execute("UPDATE payments SET amount=?, paid_total=? WHERE id=?", (mine, p["amount"], p["id"]))
    return {"paid": p["amount"], "mine": mine}


ITEM_LABELS = {
    "veg": "Vegetarian food or a non-alcoholic drink",
    "nonveg": "Contains meat, chicken, fish, egg or seafood",
    "alcohol": "Beer, wine, spirits, cocktails or any alcoholic drink",
    "shared": "Something for the whole table: water, bread basket, cover charge, a platter for everyone",
}


def label_items(items: list[dict]) -> list[tuple[str, float]]:
    """One Prism call for all items: state = the item list (billed once), one choice question per item."""
    if not items:
        return []
    state = {"bill_items": [f"{i['name']} x{i['qty']:g}" for i in items]}
    qs = {f"i{n}": {"type": "choice",
                    "instructions": f"Classify the bill item '{it['name']}' for splitting the bill.",
                    "criteria": ITEM_LABELS} for n, it in enumerate(items)}
    a = sarvam.decide(state, qs)
    return [(a[f"i{n}"].choice, round(sarvam.top_prob(a[f"i{n}"]), 3)) for n in range(len(items))]


def load(con, device, bill_id: int) -> dict | None:
    b = con.execute("SELECT * FROM bills WHERE id=? AND device=?", (bill_id, device)).fetchone()
    if not b:
        return None
    b = dict(b)
    b["items"] = [dict(r) for r in con.execute("SELECT * FROM bill_items WHERE bill_id=? AND device=? ORDER BY id",
                                               (bill_id, device))]
    b["doubtful"] = json.loads(b.pop("doubtful_json") or "[]")
    if b["status"] == "ready":
        b["check"] = check(b, b["items"])
        b["candidates"] = [] if b["payment_id"] else match_candidates(con, device, b["grand_total"], b["bill_date"],
                                                                       b["created_ms"])
    return b
