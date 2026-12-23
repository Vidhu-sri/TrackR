"""Smart labels with Sarvam Prism: category (choice), online (yes/no), impulse (5-level score), one call."""
import re

from . import sarvam

CATEGORIES = {
    "food_delivery": "Food ordered for delivery from an app such as Zomato or Swiggy",
    "groceries": "Groceries and quick-commerce such as Blinkit, Zepto, BigBasket, kirana stores",
    "dining_out": "Restaurants, cafes, bars and street food paid in person",
    "shopping": "Clothes, electronics, Amazon, Flipkart, Myntra and other shopping",
    "transport": "Cabs, autos, metro, bus, fuel, parking, Rapido, Uber, Ola",
    "bills": "Electricity, water, phone, internet, rent, subscriptions, recharges",
    "entertainment": "Movies, events, games, streaming, BookMyShow",
    "health": "Pharmacy, doctor, hospital, lab tests, gym",
    "transfers": "Money sent to a person (a friend or family member), not a business",
    "other": "None of the above, or not enough information to tell",
}
CATEGORY_NAMES = {
    "food_delivery": "Food delivery", "groceries": "Groceries", "dining_out": "Dining out",
    "shopping": "Shopping", "transport": "Transport", "bills": "Bills", "entertainment": "Entertainment",
    "health": "Health", "transfers": "Transfers", "other": "Other",
}
IMPULSE_LEVELS = [
    "Planned essential: bills, rent, groceries on a routine run, commute",
    "Mostly planned: regular purchase with a clear need",
    "Neutral: could go either way",
    "Likely impulsive: treats, small add-ons, convenience orders",
    "Very impulsive: late-night orders, repeat orders the same day, splurges",
]
CONFIDENT = 0.8


def merchant_key(merchant: str, upi_id: str | None = None) -> str:
    base = (upi_id or merchant or "").lower()
    base = base.split("@")[0] if "@" in base else base
    return re.sub(r"[^a-z0-9]+", "", base)[:40] or "unknown"


def describe(p: dict) -> dict:
    from .money import to_ist, rupees
    t = to_ist(p["paid_ms"])
    return {
        "merchant": p["merchant"],
        "upi_id": p.get("upi_id") or "",
        "amount": f"Rs {rupees(p['amount'])}",
        "time": t.strftime("%A %I:%M %p"),
    }


def label_payment(p: dict, remembered: str | None) -> dict:
    """Returns category, category_prob, needs_review, is_online, impulse. Raises SarvamError."""
    questions = {
        "online": {"type": "noul",
                   "instructions": "Was this paid for something bought online or in an app (delivery, e-commerce, "
                                   "subscription, recharge) rather than in person at a shop or counter?"},
        "impulse": {"type": "score",
                    "instructions": "How impulsive does this payment look, given what was bought and the time?",
                    "criteria": IMPULSE_LEVELS},
    }
    if not remembered:
        questions["category"] = {"type": "choice",
                                 "instructions": "Which spending category is this UPI payment?",
                                 "criteria": CATEGORIES}
    a = sarvam.decide(describe(p), questions)
    out = {"is_online": int(a["online"].noul >= 0.5), "impulse": round(float(a["impulse"].score), 2)}
    if remembered:
        out.update(category=remembered, category_prob=1.0, needs_review=0)
    else:
        prob = sarvam.top_prob(a["category"])
        out.update(category=a["category"].choice, category_prob=round(prob, 3),
                   needs_review=int(prob < CONFIDENT or a["category"].choice == "other"),
                   options=sorted(a["category"].probabilities.items(), key=lambda kv: -kv[1])[:3])
    return out
