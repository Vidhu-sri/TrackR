"""One real call to each voice and language product, before you submit. Costs a few paise.

Run from backend/: python check_voice.py   (needs SARVAM_API_KEY in ../.env)
"""
import base64
import sys

from app import langs, sarvam, voice

bad = 0


def step(name, fn):
    global bad
    try:
        print(f"ok    {name}: {str(fn())[:90]}")
    except Exception as e:  # keep going, so one run shows every problem
        bad += 1
        print(f"FAIL  {name}: {e} ({type(e.__cause__).__name__ if e.__cause__ else type(e).__name__}) "
              f"{str(getattr(e.__cause__, 'body', ''))[:200]}")


def wav(text, code, speaker):
    r = sarvam.client().text_to_speech.convert(text=text, language_code=code, model="bulbul:v4-flash", speaker=speaker,
                                               speech_sample_rate=16000)
    return base64.b64decode(r.audios[0])


for k, v in langs.LANGS.items():
    def one(k=k):
        line = voice.translate("₹260 left this week. Is this a need?", k)
        return f"{line}  [{len(voice.speak(line, k)) // 1000} KB of speech]"
    step(f"translate + speak {k}", one)
step("Saaras + 105B, who had what", lambda: voice.people(
    wav("Rahul is vegetarian and Priya did not drink.", "en-IN", "simran_en_customer"),
    [{"name": "Me", "nonveg": True, "drinks": False}]))
step("Saaras, question", lambda: voice.transcribe(wav("इस हफ्ते कितना खर्च हुआ?", "hi-IN", "aparna_hi_customer")))
step("Dictate, cash payment", lambda: voice.payment(wav("I paid forty rupees for chai.", "en-IN", "simran_en_customer")))
step("Gemma 4 on Token Factory", lambda: sarvam.chat_text("Say hello in five words.", max_tokens=60,
                                                          model=sarvam.SECOND_WRITER))
print("\nAll working." if not bad else f"\n{bad} failed: see above.")
sys.exit(bool(bad))
