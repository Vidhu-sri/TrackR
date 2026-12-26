"""Voice and translation: Saaras hears, Dictate fills a cash payment, Bulbul speaks, Sarvam Translate localises.

As everywhere in TrackR, models only hear, word and choose. Nothing here is cached or stored: these texts can hold
someone's spending, and "Delete my data" has to mean all of it.
"""
import json
import re

from . import langs, sarvam
from .nudges import _ascii_digits

MAX_AUDIO = 5 * 1024 * 1024  # 28 s of 16 kHz mono WAV is under 1 MB
_NUM = re.compile(r"\d[\d,]*(?:\.\d+)?")


def numbers(text: str) -> list[str]:
    """Every number in a text, in any Indian script, in a comparable form."""
    out = []
    for tok in _NUM.findall(_ascii_digits(text)):
        n = tok.replace(",", "")
        out.append(n.rstrip("0").rstrip(".") if "." in n else n)
    return sorted(out)


def _json(text: str):
    m = re.search(r"\{.*\}|\[.*\]", text or "", re.S)
    try:
        return json.loads(m.group(0)) if m else None
    except json.JSONDecodeError:
        return None


# ---------- ask by voice ----------

def transcribe(audio: bytes) -> dict:
    text, code = sarvam.hear(audio, "transcribe")
    if not text:
        raise sarvam.SarvamError("I didn't catch that. Try again, a little closer to the phone.")
    return {"text": text, "lang": langs.from_bcp47(code) or langs.of_text(text)}


# ---------- "Rahul is veg, Priya didn't drink" ----------

PEOPLE_SYSTEM = """You turn one spoken sentence about a restaurant bill into JSON. Output only JSON:
{"people":[{"name":"Rahul","nonveg":false,"drinks":false}]}
Rules:
- List everyone who shared the bill, once each. Call the speaker "Me".
- nonveg: did they eat non-veg food? drinks: did they drink alcohol?
- Keep the current value for anything the sentence doesn't mention. For new people, use true for nonveg and
  false for drinks unless the sentence says otherwise.
- Keep everyone already in the current list unless the sentence says they weren't there.
- Never invent people."""


def people(audio: bytes, current: list[dict]) -> dict:
    """Saaras translates the speech to English, 105B fills the table, code validates it, the user can still edit it."""
    heard, _ = sarvam.hear(audio, "translate")
    if not heard:
        raise sarvam.SarvamError("I didn't catch that. Try again, or set it by hand.")
    reply = sarvam.chat_text(f"Current list: {json.dumps(current, ensure_ascii=False)}\nSpoken: {heard}",
                             system=PEOPLE_SYSTEM, max_tokens=1200)
    return {"heard": heard, "people": clean_people(_json(reply))}


def clean_people(data) -> list[dict]:
    rows = data.get("people") if isinstance(data, dict) else data
    out, seen = [], set()
    for p in rows if isinstance(rows, list) else []:
        name = str(p.get("name") or "").strip()[:40] if isinstance(p, dict) else ""
        if name and name.lower() not in seen:
            seen.add(name.lower())
            out.append({"name": name, "nonveg": p.get("nonveg") is True, "drinks": p.get("drinks") is True})
    if not out:
        raise sarvam.SarvamError("I couldn't work out who had what. Please set it by hand.")
    return out[:30]


# ---------- cash payments, which no bank SMS ever reports ----------

PAYMENT_RULES = ('The speaker is noting a payment they made in India. Return only JSON: {"merchant": "who or what it was '
                 'paid for, 1 to 4 words, in English letters", "amount": number of rupees}. Use null for anything not said. '
                 "Never guess an amount.")


# "rupees" in the supported languages, by stem, before or after the number
_BEFORE = r"(?:₹|\brs\.?|\binr)"
_AFTER = r"(?:/-|₹|rs\b|inr\b|rupee|rupay|bucks|रु|টাকা|টাকায়|রুপি|ਰੁ|રૂ|ଟଙ୍କା|ரூ|రూ|ರೂ|രൂ)"
_MONEY = re.compile(rf"{_BEFORE}\s*(\d[\d,]*(?:\.\d+)?)|(\d[\d,]*(?:\.\d+)?)\s*{_AFTER}", re.I)


def spoken_amount(heard: str) -> tuple[float | None, bool]:
    """(amount, clear). The amount is the only number said as money ("50 rupees"), else None.

    `clear` is False when other numbers were said too: "2 teas, 50 rupees" could be 50 in all or 50 each.
    """
    text = _ascii_digits(heard)
    money = {float((a or b).replace(",", "")) for a, b in _MONEY.findall(text)}
    if len(money) != 1:
        return None, False
    amount = money.pop()
    return (amount, len(numbers(text)) == 1) if 0 < amount <= 10_000_000 else (None, False)


def payment(audio: bytes) -> dict:
    """A draft that the user must check. The model names the payment; code reads the amount from the words heard,
    and both have to agree. If they don't, the amount is left blank."""
    heard, output = sarvam.dictate(audio, PAYMENT_RULES)
    if not heard:
        raise sarvam.SarvamError("I didn't catch that. Try again, or add it by hand.")
    data = _json(output)
    data = data if isinstance(data, dict) else {}
    amount, clear = spoken_amount(heard)
    said = data.get("amount")
    if isinstance(said, bool) or not isinstance(said, (int, float)) or amount != said:
        amount, clear = None, False
    return {"heard": heard, "merchant": str(data.get("merchant") or "").strip()[:120], "amount": amount, "clear": clear}


# ---------- translate ----------

def translate(text: str, lang: str) -> str:
    """Raises if a number changed on the way, so a wrong amount can never be shown."""
    if lang == "en" or not text.strip():
        return text
    out = sarvam.translate(text, langs.LANGS[lang]["bcp47"], roman=lang == "hinglish")
    if not out or numbers(out) != numbers(text):
        raise sarvam.SarvamError("The translation changed a number, so TrackR kept the original.")
    return out


def translate_or_same(text: str, lang: str) -> str:
    try:
        return translate(text, lang)
    except sarvam.SarvamError:
        return text


_AMOUNT_LINE = re.compile(r"^(?P<who>.+?): (?P<amt>₹[\d,.]+)$")


def translate_message(text: str, lang: str) -> str:
    """The split message in a friend's language. Names and amounts are copied, never sent for translation."""
    out = []
    for line in text.splitlines():
        m = _AMOUNT_LINE.match(line)
        if m:
            who = translate("Total", lang) if m["who"] == "Total" else m["who"]
            out.append(f"{who}: {m['amt']}")
        elif not line.strip() or line.startswith("*"):
            out.append(line)  # blank, or the heading with the merchant's name
        else:
            out.append(translate(line, lang))
    return "\n".join(out)


# ---------- speak ----------

def speak(text: str, lang: str) -> str:
    """Base64 MP3."""
    lang = langs.of_text(text, lang)
    return sarvam.say(text[:1500], langs.LANGS[lang]["bcp47"], langs.LANGS[lang]["voice"])
