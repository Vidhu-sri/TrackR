"""Creative nudges: sarvam-105b and gemma4 (Token Factory) each write lines from code-computed facts, then Prism
picks the best one and its strength without knowing who wrote it.

Every number in an AI line is checked against the facts; any mismatch falls back to a handwritten line.
"""
import json
import re
import unicodedata
from concurrent.futures import ThreadPoolExecutor
from contextvars import copy_context
from datetime import timedelta
from pathlib import Path

from . import langs, sarvam
from .money import rupees, to_ms

MOMENTS = ["order_again", "late_night", "grocery_run", "near_limit", "good_streak"]
LANG_NAMES = {k: v["name"] for k, v in langs.LANGS.items()}
BACKUP = json.loads(Path(__file__).with_name("nudge_lines.json").read_text(encoding="utf-8"))
BACKUP.pop("_doc", None)
NO_REPEAT_DAYS = 14
MAX_WORDS = 14  # "under 15 words"

# Topics we never joke about. Prism also screens each line; this is a cheap first pass.
BANNED = re.compile(r"\b(fat|weight|belly|diet|calorie|obes|body|health|sick|diabet|heart attack|mom|mum|"
                    r"mother|dad|father|wife|husband|family|parents|poor|broke|poverty|beg|loser|stupid|lazy|"
                    r"idiot|shame|guilt)\w*", re.I)


def ordinal(n: int) -> str:
    if 10 <= n % 100 <= 20:
        suf = "th"
    else:
        suf = {1: "st", 2: "nd", 3: "rd"}.get(n % 10, "th")
    return f"{n}{suf}"


def clock(minute_of_day: int) -> str:
    h, m = divmod(minute_of_day, 60)
    ap = "am" if h < 12 else "pm"
    h12 = h % 12 or 12
    return f"{h12}:{m:02d} {ap}"


def pick_moment(f: dict, app_kind: str, hour: int) -> str:
    """Same rules run on the phone (NudgeEngine.java) at the moment the app opens."""
    if hour >= 23 or hour < 4:
        return "late_night"
    if f.get("near_limit") and f.get("left_till_sunday") is not None:
        return "near_limit"
    if app_kind == "grocery":
        return "grocery_run"
    if (f.get("streak_days") or 0) >= 3:
        return "good_streak"
    return "order_again"


def placeholders(f: dict, time_str: str | None = None) -> dict:
    vals = {
        "left": rupees(f["left_till_sunday"]) if f.get("left_till_sunday") is not None else None,
        "last": rupees(f["last_grocery"]) if f.get("last_grocery") else None,
        "days": str(f["streak_days"]) if f.get("streak_days") else None,
        "n": ordinal(f["next_order"]) if f.get("next_order") else None,
        "num": str(f["next_order"]) if f.get("next_order") else None,
        "orders": str(f["orders_week"]) if f.get("orders_week", 0) >= 2 else None,
        "time": time_str,
    }
    return vals


def backup_lines(lang: str, moment: str, f: dict, time_str=None) -> list[str]:
    vals = placeholders(f, time_str)
    out = []
    for tpl in BACKUP.get(lang, BACKUP["en"])[moment]:
        keys = re.findall(r"\{(\w+)\}", tpl)
        if all(vals.get(k) for k in keys):
            out.append(tpl.format(**{k: vals[k] for k in keys}))
    return out


def localise(line: str, lang: str) -> str:
    """Handwritten lines exist in English, Hinglish and Kannada. For the rest, translate the English one."""
    if lang in BACKUP:
        return line
    from .voice import translate_or_same
    return translate_or_same(line, lang)


def allowed_numbers(f: dict) -> set[str]:
    nums = set()

    def add_money(p):
        if p:
            nums.add(rupees(p).replace(",", ""))
            nums.add(str(p // 100))
            nums.add(str(round(p / 100)))

    for k in ("spent_week", "left_till_sunday", "weekly_limit", "month_target", "month_spent",
              "avg_food_order", "avg_grocery_order", "last_grocery"):
        add_money(f.get(k))
    if f.get("last_bill"):
        add_money(f["last_bill"].get("total"))
    for k in ("orders_week", "next_order", "streak_days"):
        if f.get(k):  # zero is never a fact worth quoting ("₹0 left" reads as a jab)
            nums.add(str(f[k]))
    # Clock times: the real current time if known; the usual order time only outside late night,
    # so a line can never claim "It's 9:02 pm" at 12:40 am.
    times = []
    if f.get("now_minute") is not None:
        times.append(f["now_minute"])
    if f.get("usual_minute") is not None and f.get("_moment") != "late_night":
        times.append(f["usual_minute"])
    for t in times:
        h, m = divmod(t, 60)
        nums.update({f"{h % 12 or 12}:{m:02d}", f"{h}:{m:02d}", str(h % 12 or 12)})
    return nums


def _ascii_digits(s: str) -> str:
    return "".join(str(unicodedata.decimal(c)) if c.isdigit() else c for c in s)


def numbers_ok(line: str, f: dict) -> bool:
    """Every number in the line (₹ amounts, counts, ordinals, times, any script) must be a fact."""
    text = _ascii_digits(line)
    allowed = allowed_numbers(f)
    for tok in re.findall(r"\d{1,2}:\d{2}|\d[\d,]*(?:\.\d+)?", text):
        norm = tok.replace(",", "")
        if norm.endswith(".00"):
            norm = norm[:-3]
        if norm not in allowed:
            return False
    return True


def norm_line(s: str) -> str:
    return re.sub(r"\W+", " ", s.lower()).strip()


def recent_lines(con, device, now) -> set[str]:
    since = to_ms(now - timedelta(days=NO_REPEAT_DAYS))
    rows = con.execute("SELECT line FROM nudge_events WHERE device=? AND action='shown' AND created_ms>=? "
                       "UNION SELECT line FROM nudges WHERE device=? AND created_ms>=?",
                       (device, since, device, since)).fetchall()
    return {norm_line(r[0]) for r in rows}


def _whole(p: int) -> str:
    return rupees(round(p / 100) * 100)


def facts_for_prompt(f: dict, moment: str) -> dict:
    """Plain, pre-formatted facts so the model copies numbers instead of computing them.
    Amounts are whole rupees: "₹429" reads better in a joke than "₹428.92"."""
    rupees = lambda p: _whole(p)
    out = {"situation": moment.replace("_", " ")}
    if f.get("left_till_sunday") is not None:
        out["money_left_till_sunday"] = f"₹{rupees(f['left_till_sunday'])}"
    out["spent_this_week"] = f"₹{rupees(f['spent_week'])} ({f['scope']})"
    if f["orders_week"] >= 2:
        out["food_orders_so_far_this_week"] = f["orders_week"]
    out["this_order_would_be_this_weeks"] = ordinal(f["next_order"])
    if f.get("streak_days"):
        out["days_since_last_food_order"] = f["streak_days"]
    if f.get("now_minute") is not None:
        out["time_now"] = clock(f["now_minute"])
    if f.get("usual_minute") is not None and moment != "late_night":
        out["usual_order_time"] = clock(f["usual_minute"])
    if f.get("avg_food_order"):
        out["average_food_order"] = f"₹{rupees(f['avg_food_order'])}"
    if moment == "grocery_run" and f.get("last_grocery"):
        out["last_grocery_run_cost"] = f"₹{rupees(f['last_grocery'])}"
    if f.get("last_bill"):
        out["last_bill"] = f"{f['last_bill']['merchant']}, ₹{rupees(f['last_bill']['total'])}"
    return out


SYSTEM = """You write the one-line nudge TrackR shows when someone opens a food or grocery app.
Food apps send witty notifications to make people order; you use the same charm to make them pause.
Rules:
- Under 15 words. Funny, warm, specific. Use one real number from the facts where possible, copied exactly.
- Never invent a number. Never do maths. Only numbers that appear in the facts.
- Tease the habit, never the person. No jokes about weight, body, health, family or being poor. No insults, no guilt.
- Do not copy real brand ads or slogans.
- Output exactly 5 different lines, one per line, no numbering, no quotes, nothing else."""

EXAMPLES = """Tone examples (do not reuse them):
4th order this week. Your kitchen has filed a missing person report.
It's 12:40 am. Are you hungry, or just awake?
3 days, zero orders. Your bank balance is blushing."""


def write_candidates(f: dict, moment: str, lang: str, model=sarvam.CHAT_MODEL) -> list[str]:
    prompt = (f"Language: {LANG_NAMES.get(lang, 'English')}\nMoment: {moment.replace('_', ' ')}\n"
              f"Facts: {json.dumps(facts_for_prompt(f, moment), ensure_ascii=False)}\n\n{EXAMPLES}\n\n"
              "Write the 5 lines now.")
    text = sarvam.chat_text(prompt, system=SYSTEM, max_tokens=1200, model=model)
    lines = []
    for raw in text.splitlines():
        s = re.sub(r"^\s*(?:[-*•]|\d+[.)])\s+", "", raw).strip().strip('"“”')
        if s:
            lines.append(s)
    return lines[:5]


WRITERS = {sarvam.CHAT_MODEL: "Sarvam 105B", sarvam.SECOND_WRITER: "Gemma 4 on Sarvam Token Factory"}


def two_writers(f: dict, moment: str, lang: str) -> dict[str, str]:
    """{line: writer}. Both write at the same time (copy_context keeps the visitor's call budget). One failing is fine; both failing raises."""
    with ThreadPoolExecutor(max_workers=2) as ex:
        jobs = [(m, ex.submit(copy_context().run, write_candidates, f, moment, lang, m)) for m in WRITERS]
        out, error = {}, None
        for model, job in jobs:
            try:
                for s in job.result():
                    out.setdefault(s, WRITERS[model])
            except sarvam.SarvamError as e:
                error = error or e
    if not out and error:
        raise error
    return out


def screen(lines: list[str], f: dict, recent: set[str]) -> list[str]:
    ok = []
    for s in lines:
        if len(s.split()) > MAX_WORDS or BANNED.search(s) or not numbers_ok(s, f) or norm_line(s) in recent \
                or re.search(r"\b1 (orders|days|times|visits)\b", s, re.I):
            continue
        ok.append(s)
    return ok


def choose(lines: list[str], f: dict, moment: str) -> tuple[str, str] | None:
    """Prism: best line (choice), strength (gentle|strong), and a safety yes/no per line, in one call."""
    ids = {f"l{i}": s for i, s in enumerate(lines)}
    questions = {
        "best": {"type": "choice",
                 "instructions": "Which nudge line is the funniest and most specific to these facts while staying "
                                 "kind, grammatical and natural? It should make the reader smile and pause before "
                                 "ordering.",
                 "criteria": ids},
        "strength": {"type": "choice",
                     "instructions": "How firmly should TrackR nudge right now, given the facts?",
                     "criteria": {"gentle": "Spending is on track; a light, playful reminder is enough",
                                  "strong": "Close to or over the limit, or many orders already; nudge firmly"}},
    }
    for i, s in ids.items():
        questions[f"unsafe_{i}"] = {"type": "noul",
                                    "instructions": f"Does the line '{s}' insult the reader, make them feel guilty, "
                                                    "or joke about weight, body, health, family or being poor?"}
    a = sarvam.decide({"facts": facts_for_prompt(f, moment), "lines": ids}, questions)
    safe = [i for i in ids if a[f"unsafe_{i}"].noul < 0.5]
    if not safe:
        return None
    best = max(safe, key=lambda i: a["best"].probabilities.get(i, 0))
    return ids[best], a["strength"].choice


def generate(con, device, f: dict, moment: str, lang: str, now) -> dict:
    """Returns {moment, line, strength, source, error?}. Never raises: falls back to a backup line."""
    recent = recent_lines(con, device, now)
    f = {**f, "_moment": moment}
    error = None
    try:
        written = two_writers(f, moment, lang)
        cands = screen(list(written), f, recent)
        if cands:
            picked = choose(cands, f, moment)
            if picked:
                return {"moment": moment, "line": picked[0], "strength": picked[1], "source": "ai",
                        "writer": written[picked[0]]}
        error = "No AI line passed the checks"
    except sarvam.SarvamError as e:
        error = str(e)
    lines = [s for s in backup_lines(lang, moment, f, None) if norm_line(s) not in recent] \
        or backup_lines(lang, moment, f, None)
    strength = "strong" if moment == "near_limit" else "gentle"
    return {"moment": moment, "line": localise(lines[0], lang) if lines else None, "strength": strength, "source": "backup",
            "error": error}
