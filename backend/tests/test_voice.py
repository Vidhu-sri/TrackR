"""Voice, translation and the demo limits, with a stand-in Sarvam client."""
import json
from types import SimpleNamespace as NS

import pytest
from fastapi.testclient import TestClient

from app import config, langs, limits, nudges, sarvam, voice

WAV = b"RIFF\x24\x00\x00\x00WAVEfmt " + b"\x00" * 40


class Fake:
    """Records calls and returns what each test sets."""

    def __init__(self):
        self.calls, self.transcript, self.code = [], "hello", "en-IN"
        self.reply, self.dictated, self.output = "ok", "", ""
        self.translated = lambda text: "अनुवाद " + text
        self.fail_model = None
        self.speech_to_text = NS(transcribe=self._stt)
        self.dictate = NS(transcribe=self._dictate)
        self.text_to_speech = NS(convert=self._tts)
        self.text = NS(translate=self._translate)
        self.chat = NS(completions_v2=self._chat)
        self.decisions = NS(create=self._decide)

    def _stt(self, **kw):
        self.calls.append(("stt", kw)); return NS(transcript=self.transcript, language_code=self.code)

    def _dictate(self, **kw):
        self.calls.append(("dictate", kw)); return NS(text=self.dictated, output=NS(text=self.output, degraded=None))

    def _tts(self, **kw):
        self.calls.append(("tts", kw)); return NS(audios=["QUJD"])

    def _translate(self, **kw):
        self.calls.append(("translate", kw)); return NS(translated_text=self.translated(kw["input"]))

    def _chat(self, **kw):
        self.calls.append(("chat", kw))
        if kw["model"] == self.fail_model:
            raise RuntimeError("down")
        text = self.reply(kw) if callable(self.reply) else self.reply
        return NS(choices=[NS(message=NS(content=text, tool_calls=None))])

    def _decide(self, **kw):
        ids = kw["questions"]["best"]["criteria"]
        probs = {k: 0.1 for k in ids}; probs[list(ids)[-1]] = 0.9
        a = {k: NS(noul=0.0) for k in kw["questions"] if k.startswith("unsafe")}
        return NS(answers={**a, "best": NS(choice=list(ids)[-1], probabilities=probs), "strength": NS(choice="gentle")})


@pytest.fixture()
def fake(monkeypatch):
    f = Fake()
    monkeypatch.setattr(config, "SARVAM_API_KEY", "test")
    monkeypatch.setattr(sarvam, "_client", f)
    limits._calls.clear()
    return f


@pytest.fixture()
def c(fake):
    from app.main import app
    t = TestClient(app)
    t.headers["X-TrackR-Token"] = t.post("/api/demo").json()["token"]
    return t


def send(c, path, **data):
    return c.post(path, files={"file": ("speech.wav", WAV, "audio/wav")}, data=data)


def test_ten_indian_languages_can_be_saved(c):
    indian = [k for k in langs.LANGS if k not in ("en", "hinglish")]
    assert len(indian) == 10
    for k in langs.LANGS:
        assert c.put("/api/settings", json={"lang": k}).status_code == 200
    assert c.put("/api/settings", json={"lang": "fr"}).status_code == 422


def test_voice_question_returns_text_and_language(c, fake):
    fake.transcript, fake.code = "எவ்வளவு செலவு?", "ta-IN"
    assert send(c, "/api/voice/ask").json() == {"text": "எவ்வளவு செலவு?", "lang": "ta"}
    fake.transcript = ""
    assert send(c, "/api/voice/ask").status_code == 503


def test_audio_is_checked(c):
    assert c.post("/api/voice/ask", files={"file": ("x.wav", b"not audio", "audio/wav")}).status_code == 400
    big = WAV + b"\x00" * voice.MAX_AUDIO
    assert c.post("/api/voice/ask", files={"file": ("x.wav", big, "audio/wav")}).status_code == 400


def test_who_had_what_by_voice(c, fake):
    fake.reply = 'Sure: {"people":[{"name":"Me","nonveg":true,"drinks":false},{"name":"Rahul","nonveg":false,"drinks":true},{"name":"rahul"}]}'
    r = send(c, "/api/voice/people", current=json.dumps([{"name": "Me", "nonveg": True, "drinks": False}])).json()
    assert r["people"] == [{"name": "Me", "nonveg": True, "drinks": False}, {"name": "Rahul", "nonveg": False, "drinks": True}]
    fake.reply = "no idea"
    assert "by hand" in send(c, "/api/voice/people").json()["detail"]
    assert send(c, "/api/voice/people", current="oops").status_code == 400


@pytest.mark.parametrize("heard,said,amount,clear", [
    ("Paid ₹40 for chai.", 40, 40, True),
    ("Paid ₹40 for chai.", 400, None, False),                       # invented by the model
    ("2 teas, 50 rupees", 2, None, False),                          # a real number, but not the money
    ("2 teas, 50 rupees", 50, 50, False),                           # 50 in all or 50 each: ask
    ("50 rupees tea and 30 rupees samosa", 80, None, False),
    ("Chai 40", 40, None, False),                                   # never said as money
    ("चाय के लिए ४० रुपये दिए", 40, 40, True),
    ("ಚಹಾಗೆ 40 ರೂಪಾಯಿ", 40, 40, True), ("தேநீர் 40 ரூபாய்", 40, 40, True), ("టీ 40 రూపాయలు", 40, 40, True),
    ("ചായ 40 രൂപ", 40, 40, True), ("চা 40 টাকা", 40, 40, True), ("ચા 40 રૂપિયા", 40, 40, True),
    ("ਚਾਹ 40 ਰੁਪਏ", 40, 40, True), ("ଚା 40 ଟଙ୍କା", 40, 40, True), ("Auto Rs. 1,250", 1250, 1250, True),
])
def test_cash_amount_must_be_the_money_that_was_said(c, fake, heard, said, amount, clear):
    fake.dictated, fake.output = heard, json.dumps({"merchant": "Chai", "amount": said})
    r = send(c, "/api/voice/payment").json()
    assert (r["amount"], r["clear"]) == (amount, clear)


def test_cash_draft_survives_a_bad_model_reply(c, fake):
    fake.dictated, fake.output = "Paid ₹40 for chai.", "not json"
    assert send(c, "/api/voice/payment").json()["amount"] is None


def test_a_real_repeat_can_be_saved_but_sms_repeats_cannot(c):
    p = {"amount_paise": 4000, "merchant": "Repeat Chai", "paid_ms": 1798286400000}
    add = lambda source, **k: c.post("/api/payments", json={"source": source, "payments": [{**p, **k}]}).json()
    assert add("manual")["added"] == 1
    r = add("manual")
    assert r["added"] == 0 and r["duplicates"] == 1
    assert add("manual", repeat=True)["added"] == 1
    assert add("sms", repeat=True)["added"] == 0


def test_translation_never_changes_a_number(c, fake):
    msg = "*Cafe 1947* split (via TrackR)\n\nRahul: ₹1,234.50\n\nTotal: ₹2,000\nSplit by what each person ate."
    out = c.post("/api/translate", json={"text": msg, "lang": "hi"}).json()["text"].splitlines()
    assert out[0] == "*Cafe 1947* split (via TrackR)" and out[2] == "Rahul: ₹1,234.50"
    assert out[4].endswith(": ₹2,000") and out[5].startswith("अनुवाद")
    sent = [kw["input"] for n, kw in fake.calls if n == "translate"]
    assert not any("Rahul" in s or "₹" in s for s in sent)     # names and amounts stay here
    fake.translated = lambda text: "₹900 बचे"
    with pytest.raises(sarvam.SarvamError):
        voice.translate("₹90 left", "hi")
    assert voice.translate_or_same("₹90 left", "hi") == "₹90 left"


def test_numbers_match_across_scripts():
    assert voice.numbers("₹1,234.50 and 4") == voice.numbers("₹೧,೨೩೪.೫ ೪")


def test_speech_uses_the_language_of_the_text(c, fake):
    assert c.post("/api/speak", json={"text": "ನಮಸ್ಕಾರ", "lang": "en"}).json()["audio_b64"] == "QUJD"
    assert fake.calls[-1][1]["language_code"] == "kn-IN"
    c.post("/api/speak", json={"text": "नमस्कार", "lang": "mr"})
    assert fake.calls[-1][1]["language_code"] == "mr-IN"
    c.post("/api/speak", json={"text": "നമസ്കാരം", "lang": "ml"})
    assert "speaker" not in fake.calls[-1][1]


def test_two_writers_and_one_can_fail(c, fake):
    fake.reply = lambda kw: "Your stove misses you." if kw["model"] == "sarvam-105b" else "Your pans want a hug."
    n = c.post("/api/nudge/preview", json={"app": "zomato", "hour": 20}).json()
    assert n["source"] == "ai" and n["writer"].startswith("Gemma") and n["line"] == "Your pans want a hug."
    fake.reply, fake.fail_model = "Your kettle says hello.", "gemma4"
    n = c.post("/api/nudge/preview", json={"app": "zomato", "hour": 20}).json()
    assert n["writer"] == "Sarvam 105B"


def test_backup_lines_are_translated_for_new_languages(c, fake):
    c.put("/api/settings", json={"lang": "ta"})
    n = c.post("/api/nudge/preview", json={"app": "gpay", "hour": 12}).json()
    assert n["line"].startswith("अनुवाद")
    c.put("/api/settings", json={"lang": "kn"})                # handwritten already
    assert not c.post("/api/nudge/preview", json={"app": "gpay", "hour": 12}).json()["line"].startswith("अनुवाद")


def test_daily_cap_falls_back_instead_of_breaking(c, monkeypatch):
    monkeypatch.setattr(limits, "DAILY", 0)
    r = c.post("/api/chat", json={"messages": [{"role": "user", "content": "hi"}]})
    assert r.status_code == 503 and "limit" in r.json()["detail"]
    assert c.post("/api/nudge/preview", json={"app": "zomato", "hour": 20}).json()["source"] == "backup"


def paid(fake):
    return len(fake.calls)


def test_payment_uploads_use_the_visitor_budget_and_lose_nothing(c, fake, monkeypatch):
    """One upload can hold 500 payments, each labelled in the background."""
    asked = []
    monkeypatch.setattr(fake.decisions, "create", lambda **kw: asked.append(1) or (_ for _ in ()).throw(RuntimeError()))
    monkeypatch.setattr(limits, "PER_VISITOR", 5)
    pays = [{"amount_paise": 1000 + i, "merchant": f"Shop {i}", "ref_no": f"r{i}", "paid_ms": 1798286400000 + i} for i in range(200)]
    assert c.post("/api/payments", json={"payments": pays}).json()["added"] == 200
    assert len(asked) + paid(fake) <= 5
    rows = c.get("/api/payments?period=custom&start=2026-12-26&end=2026-12-27").json()["payments"]
    kept = [r for r in rows if r["merchant"].startswith("Shop ")]
    assert len(kept) == 200 and all(r["needs_review"] for r in kept)


def test_long_translations_and_both_writers_use_the_budget(c, fake, monkeypatch):
    monkeypatch.setattr(limits, "PER_VISITOR", 4)
    r = c.post("/api/translate", json={"text": "\n".join(["hello there"] * 100), "lang": "hi"})
    assert r.status_code == 503 and paid(fake) == 4
    limits._calls.clear(); fake.calls.clear()
    monkeypatch.setattr(limits, "PER_VISITOR", 1)
    c.post("/api/nudge/preview", json={"app": "zomato", "hour": 20})
    assert paid(fake) == 1
    assert c.get("/api/dashboard").status_code == 200


def test_daily_count_survives_a_restart(monkeypatch, tmp_path):
    monkeypatch.setattr(config, "DB_PATH", tmp_path / "t.db")
    monkeypatch.setattr(limits, "DAILY", 2)
    assert limits.refusal() is None and limits.refusal() is None
    limits._calls.clear()  # what a new process starts with
    assert "limit" in limits.refusal()


def test_nothing_personal_is_cached(c, fake):
    for _ in range(2):
        c.post("/api/speak", json={"text": "You spent ₹900"})
        c.post("/api/translate", json={"text": "You owe me", "lang": "hi"})
    assert [n for n, _ in fake.calls].count("tts") == 2 and [n for n, _ in fake.calls].count("translate") == 2
    assert not any(hasattr(f, "cache_info") for f in vars(voice).values())
