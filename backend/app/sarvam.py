"""The only module that talks to Sarvam. Every call has a token cap, a timeout and a clear error.

Models: sarvam-105b (chat, tool calling), sarvam-prism (decisions), Document AI Extract.
"""
import json
import logging

from . import config

log = logging.getLogger("trackr.sarvam")

CHAT_MODEL = "sarvam-105b"
PRISM_MODEL = "sarvam-prism"
TERMINAL = {"completed", "partially_completed", "failed", "rejected"}

_client = None


class SarvamError(Exception):
    """Message is safe to show the user."""


def client():
    global _client
    if not config.SARVAM_API_KEY:
        raise SarvamError("Sarvam isn't set up on the server yet. You can carry on by hand.")
    if _client is None:
        from sarvamai import SarvamAI
        _client = SarvamAI(api_subscription_key=config.SARVAM_API_KEY, timeout=60)
    return _client


def _fail(what, e):
    # Log the error type and status only: never request bodies (they can hold personal data).
    status = getattr(e, "status_code", None)
    log.warning("sarvam %s failed: %s %s", what, type(e).__name__, status or "")
    if status == 429:
        msg = "Sarvam is busy right now. Try again in a minute, or carry on by hand."
    elif status in (402,):
        msg = "The Sarvam account is out of credits. You can carry on by hand."
    elif status in (401, 403):
        msg = "The server's Sarvam key was rejected. You can carry on by hand."
    else:
        msg = f"Couldn't reach Sarvam for {what}. You can carry on by hand."
    raise SarvamError(msg) from e


def chat(messages, max_tokens=900, tools=None, reasoning_effort="low"):
    """Returns the assistant message object. Retries once without reasoning if the reply is empty."""
    kw = dict(model=CHAT_MODEL, messages=messages, max_tokens=max_tokens)
    if tools:
        kw["tools"] = tools
    if reasoning_effort:
        kw["reasoning_effort"] = reasoning_effort
    try:
        r = client().chat.completions_v2(**kw)
        msg = r.choices[0].message
        if not (msg.content or "").strip() and not getattr(msg, "tool_calls", None):
            # Reasoning ate the budget (finish_reason == "length"): retry once with reasoning off.
            kw["reasoning_effort"] = "none"
            r = client().chat.completions_v2(**kw)
            msg = r.choices[0].message
    except SarvamError:
        raise
    except Exception as e:  # network, 4xx/5xx, validation
        _fail("chat", e)
    if not (msg.content or "").strip() and not getattr(msg, "tool_calls", None):
        raise SarvamError("Sarvam returned an empty reply. Try again, or carry on by hand.")
    return msg


def chat_text(prompt, system=None, max_tokens=900):
    msgs = ([{"role": "system", "content": system}] if system else []) + [{"role": "user", "content": prompt}]
    return chat(msgs, max_tokens=max_tokens).content.strip()


def decide(state, questions):
    """Prism. Returns {question_id: answer} where answers have .choice/.probabilities/.noul/.score."""
    try:
        r = client().decisions.create(model=PRISM_MODEL, state=state, questions=questions)
        return r.answers
    except SarvamError:
        raise
    except Exception as e:
        _fail("labelling", e)


def top_prob(answer):
    return float(answer.probabilities[answer.choice])


def extract_start(data: bytes, filename: str, content_type: str, schema: dict) -> str:
    import io
    try:
        job = client().doc_ai.extract(
            file=[(filename, io.BytesIO(data), content_type)],
            schema=json.dumps(schema),
            language="en-IN",
            output_format="json",
        )
        return job.job_id
    except SarvamError:
        raise
    except Exception as e:
        _fail("reading the bill", e)


def extract_status(job_id: str) -> str:
    try:
        return client().doc_ai.get_status(job_id=job_id).status.lower()
    except SarvamError:
        raise
    except Exception as e:
        _fail("reading the bill", e)


def extract_results(job_id: str) -> tuple[dict, dict]:
    """Returns (result fields, annotations with per-field confidence)."""
    try:
        r = client().doc_ai.get_results(job_id=job_id)
    except SarvamError:
        raise
    except Exception as e:
        _fail("reading the bill", e)
    ann = getattr(r, "annotations", None) or {}
    if not isinstance(ann, dict):
        ann = json.loads(json.dumps(ann, default=lambda o: getattr(o, "__dict__", str(o))))
    return (r.result or {}), ann
