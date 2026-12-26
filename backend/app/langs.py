"""Languages TrackR works in: nudges, chat, voice in, voice out and split messages.

`bcp47` is the code Saaras, Bulbul and Sarvam Translate use. `voice` is a bulbul:v4-flash persona
(Malayalam and Odia have none of their own, so they use Bulbul's default voice).
"""
LANGS = {
    "en": {"name": "English", "native": "English", "bcp47": "en-IN", "voice": "simran_en_customer"},
    "hinglish": {"name": "Hinglish (Hindi in Roman letters mixed with English)", "native": "Hinglish",
                 "bcp47": "hi-IN", "voice": "simran_enhi_customer"},
    "hi": {"name": "Hindi (Devanagari script)", "native": "हिन्दी", "bcp47": "hi-IN", "voice": "aparna_hi_customer"},
    "kn": {"name": "Kannada (Kannada script)", "native": "ಕನ್ನಡ", "bcp47": "kn-IN", "voice": "chaitra_kn_conversation"},
    "ta": {"name": "Tamil (Tamil script)", "native": "தமிழ்", "bcp47": "ta-IN", "voice": "gokul_ta_narration"},
    "te": {"name": "Telugu (Telugu script)", "native": "తెలుగు", "bcp47": "te-IN", "voice": "kavitha_te_conversation"},
    "ml": {"name": "Malayalam (Malayalam script)", "native": "മലയാളം", "bcp47": "ml-IN", "voice": None},
    "mr": {"name": "Marathi (Devanagari script)", "native": "मराठी", "bcp47": "mr-IN", "voice": "ishita_mr_conversational"},
    "bn": {"name": "Bengali (Bengali script)", "native": "বাংলা", "bcp47": "bn-IN", "voice": "roopa_bn_conversational"},
    "gu": {"name": "Gujarati (Gujarati script)", "native": "ગુજરાતી", "bcp47": "gu-IN", "voice": "bhavik_gu_conversation"},
    "pa": {"name": "Punjabi (Gurmukhi script)", "native": "ਪੰਜਾਬੀ", "bcp47": "pa-IN", "voice": "anand_pa_conversation"},
    "od": {"name": "Odia (Odia script)", "native": "ଓଡ଼ିଆ", "bcp47": "od-IN", "voice": None},
}
PATTERN = "^(" + "|".join(LANGS) + ")$"

_SCRIPTS = [(0x0900, 0x097F, "hi"), (0x0980, 0x09FF, "bn"), (0x0A00, 0x0A7F, "pa"), (0x0A80, 0x0AFF, "gu"),
            (0x0B00, 0x0B7F, "od"), (0x0B80, 0x0BFF, "ta"), (0x0C00, 0x0C7F, "te"), (0x0C80, 0x0CFF, "kn"),
            (0x0D00, 0x0D7F, "ml")]


def of_text(text: str, hint: str | None = None) -> str:
    """Language of a text by its script. Hindi and Marathi share one, so `hint` settles that case."""
    counts: dict[str, int] = {}
    for ch in text:
        for lo, hi, code in _SCRIPTS:
            if lo <= ord(ch) <= hi:
                counts[code] = counts.get(code, 0) + 1
                break
    if not counts:
        return hint if hint in ("en", "hinglish") else "en"
    best = max(counts, key=counts.get)
    return "mr" if best == "hi" and hint == "mr" else best


def from_bcp47(code: str | None) -> str | None:
    if code == "or-IN":
        code = "od-IN"
    return next((k for k, v in LANGS.items() if v["bcp47"] == code and k != "hinglish"), None)
