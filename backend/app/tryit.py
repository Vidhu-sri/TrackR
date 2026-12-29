"""The website's "Try it" page: real features on what the visitor types or says, with no payment history behind them.

Nothing here is stored. Bills use the same /api/bills routes as the dashboard.
"""
import json
import time
from datetime import datetime

from fastapi import APIRouter
from pydantic import BaseModel, Field

from . import labels, money, sarvam, voice
from .money import IST, rupees

router = APIRouter()


def verdict(facts: dict, can_buy: bool = True) -> dict:
    """Prism decides, 105B explains. Code checks that the explanation only uses numbers it was given."""
    choices = {"buy": "Affordable within what is left and sensible to buy now",
               "wait": "Useful, but better to wait until next month or until it is on sale",
               "skip": "Not affordable or not worth it given what is left"}
    if not can_buy:
        del choices["buy"]
    a = sarvam.decide(facts, {"verdict": {"type": "choice", "criteria": choices,
                                          "instructions": "Given the budget facts, should this person buy the item now?"}})["verdict"]
    probs = {k: round(v, 3) for k, v in a.probabilities.items()}
    try:
        why = sarvam.chat_text(
            f"Facts: {json.dumps(facts, ensure_ascii=False)}\nDecision: {a.choice}.\n"
            "Explain this decision in exactly two short, kind sentences. Use only numbers from the facts; "
            "do no maths.", max_tokens=700)
        known = set(voice.numbers(json.dumps(facts, ensure_ascii=False)))
        if not set(voice.numbers(why)) <= known:
            why = ""
    except sarvam.SarvamError:
        why = ""
    return {"verdict": a.choice, "probability": probs[a.choice], "probabilities": probs, "facts": facts,
            "why": why or f"It costs {facts['price']}, with {facts.get('left_this_month', 'no target set')} left this month."}


class Buy(BaseModel):
    item: str = Field(min_length=1, max_length=120, pattern=r"\S")
    price: float = Field(ge=1, le=10_000_000)
    left: float = Field(ge=0, le=100_000_000)


@router.post("/api/try/buy")
def buy(b: Buy):
    price, left = int(round(b.price * 100)), int(round(b.left * 100))
    now = datetime.now(IST)
    days = money.days_in_month(now) - now.day + 1  # today counts
    facts = {"item": b.item.strip(), "price": f"₹{rupees(price)}", "left_this_month": f"₹{rupees(left)}",
             "days_left_in_month": days, "safe_to_spend_per_day": f"₹{rupees(left // days)}"}
    if price <= left:
        facts.update(price_as_percent_of_what_is_left=f"{round(100 * price / left)}%",
                     left_after_buying=f"₹{rupees(left - price)}",
                     per_day_after_buying=f"₹{rupees((left - price) // days)}")
    else:
        facts["short_by"] = f"₹{rupees(price - left)}"
    return verdict(facts, can_buy=price <= left)


class Spend(BaseModel):
    what: str = Field(min_length=1, max_length=120, pattern=r"\S")
    amount: float = Field(ge=1, le=10_000_000)


@router.post("/api/try/label")
def label(s: Spend):
    a = labels.label_payment({"merchant": s.what.strip(), "amount": int(round(s.amount * 100)), "paid_ms": int(time.time() * 1000)}, None)
    return {"category": labels.CATEGORY_NAMES[a["category"]], "sure": a["category_prob"]}
