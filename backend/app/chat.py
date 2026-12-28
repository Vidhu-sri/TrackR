"""Chat with sarvam-105b using read-only tools. No free-form SQL: each tool is a fixed, scoped query."""
import json

from . import bills, sarvam, stats
from .labels import CATEGORIES
from .money import rupees, to_ist

PERIODS = ["this_week", "last_week", "this_month", "last_month", "last_30_days"]
CAT_ENUM = list(CATEGORIES)

TOOLS = [
    {"type": "function", "function": {
        "name": "get_spend",
        "description": "Total amount spent and number of payments in a period, optionally for one category.",
        "parameters": {"type": "object", "properties": {
            "period": {"type": "string", "enum": PERIODS},
            "category": {"type": "string", "enum": CAT_ENUM}}, "required": ["period"]}}},
    {"type": "function", "function": {
        "name": "list_payments",
        "description": "List individual payments in a period, newest first, optionally filtered by category or "
                       "merchant name.",
        "parameters": {"type": "object", "properties": {
            "period": {"type": "string", "enum": PERIODS},
            "category": {"type": "string", "enum": CAT_ENUM},
            "merchant": {"type": "string", "description": "Part of the merchant name, e.g. zomato"},
            "limit": {"type": "integer", "description": "At most this many, default 10, max 30"}},
            "required": ["period"]}}},
    {"type": "function", "function": {
        "name": "compare_periods",
        "description": "Compare spending between two periods, overall and by category, with the difference.",
        "parameters": {"type": "object", "properties": {
            "period_a": {"type": "string", "enum": PERIODS},
            "period_b": {"type": "string", "enum": PERIODS}}, "required": ["period_a", "period_b"]}}},
    {"type": "function", "function": {
        "name": "get_bill_items",
        "description": "Items, labels and totals of an uploaded bill. Without bill_id, returns the latest bill.",
        "parameters": {"type": "object", "properties": {"bill_id": {"type": "integer"}}}}},
]

SYSTEM = """You are TrackR, a calm, friendly money coach for someone in India.
Answer questions about their spending using ONLY the tools. Every number you state must come from a tool result;
never calculate new totals yourself (differences are given by compare_periods).
Reply in the same language and script the user writes in (English, Hindi, Kannada, Tamil, Telugu,
Malayalam, Marathi, Bengali, Gujarati, Punjabi, Odia, Hinglish).
Keep answers short: 1 to 4 sentences. Amounts are in rupees, written like ₹1,234."""


def _period(con, device, now, period):
    s, e, label = stats.period_range(period if period in PERIODS else "this_month", now)
    return s, e, label


def run_tool(con, device, now, name, args) -> dict:
    if name == "get_spend":
        s, e, label = _period(con, device, now, args.get("period"))
        cat = args.get("category") if args.get("category") in CATEGORIES else None
        t, c = stats.total(con, device, s, e, cat)
        return {"period": label, "category": cat or "all", "total": f"₹{rupees(t)}", "payments": c}
    if name == "list_payments":
        s, e, label = _period(con, device, now, args.get("period"))
        cat = args.get("category") if args.get("category") in CATEGORIES else None
        lim = max(1, min(int(args.get("limit") or 10), 30))
        rows = stats.payments(con, device, s, e, cat, args.get("merchant"), lim)
        return {"period": label, "payments": [
            {"merchant": p["merchant"], "amount": f"₹{rupees(p['amount'])}", "category": p["category"],
             "when": to_ist(p["paid_ms"]).strftime("%d %b %I:%M %p"),
             **({"paid_in_full": f"₹{rupees(p['paid_total'])}", "note": "bill was split; amount is the user's own share"}
                if p["paid_total"] else {})} for p in rows]}
    if name == "compare_periods":
        out = {}
        for key in ("period_a", "period_b"):
            s, e, label = _period(con, device, now, args.get(key))
            t, c = stats.total(con, device, s, e)
            out[key] = {"label": label, "total_paise": t, "count": c,
                        "by_category": {x["category"]: x["amount"] for x in stats.by_category(con, device, s, e)}}
        a, b = out["period_a"], out["period_b"]
        cats = sorted(set(a["by_category"]) | set(b["by_category"]))
        return {
            "period_a": {"label": a["label"], "total": f"₹{rupees(a['total_paise'])}", "payments": a["count"]},
            "period_b": {"label": b["label"], "total": f"₹{rupees(b['total_paise'])}", "payments": b["count"]},
            "difference_a_minus_b": f"₹{rupees(a['total_paise'] - b['total_paise'])}",
            "by_category": {c: {"a": f"₹{rupees(a['by_category'].get(c, 0))}",
                                "b": f"₹{rupees(b['by_category'].get(c, 0))}",
                                "difference": f"₹{rupees(a['by_category'].get(c, 0) - b['by_category'].get(c, 0))}"}
                            for c in cats},
        }
    if name == "get_bill_items":
        bid = args.get("bill_id")
        if not bid:
            r = con.execute("SELECT id FROM bills WHERE device=? AND status='ready' ORDER BY created_ms DESC LIMIT 1",
                            (device,)).fetchone()
            bid = r[0] if r else None
        b = bills.load(con, device, int(bid)) if bid else None
        if not b:
            return {"error": "No bill uploaded yet"}
        return {"merchant": b["merchant"], "date": b["bill_date"], "grand_total": f"₹{rupees(b['grand_total'] or 0)}",
                "items": [{"name": i["name"], "qty": i["qty"], "amount": f"₹{rupees(i['line_total'])}",
                           "label": i["label"]} for i in b["items"]]}
    return {"error": f"Unknown tool {name}"}


def answer(con, device, now, history: list[dict], max_rounds=4) -> dict:
    """history: [{role: user|assistant, content}]. Returns {reply, tools_used}."""
    msgs = [{"role": "system", "content": SYSTEM}] + [
        {"role": m["role"], "content": str(m["content"])[:2000]} for m in history[-10:]
        if m.get("role") in ("user", "assistant")]
    used = []
    for _ in range(max_rounds):
        msg = sarvam.chat(msgs, max_tokens=1500, tools=TOOLS)
        calls = getattr(msg, "tool_calls", None) or []
        if not calls:
            return {"reply": (msg.content or "").strip(), "tools_used": used}
        msgs.append({"role": "assistant", "content": msg.content or "", "tool_calls": [
            {"id": c.id, "type": "function", "function": {"name": c.function.name, "arguments": c.function.arguments}}
            for c in calls]})
        for c in calls:
            try:
                args = json.loads(c.function.arguments or "{}")
            except json.JSONDecodeError:
                args = {}
            result = run_tool(con, device, now, c.function.name, args)
            used.append(c.function.name)
            msgs.append({"role": "tool", "tool_call_id": c.id, "content": json.dumps(result, ensure_ascii=False)})
    msg = sarvam.chat(msgs, max_tokens=1200)
    return {"reply": (msg.content or "").strip(), "tools_used": used}
