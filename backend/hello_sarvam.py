"""Step 1 smoke test: one sarvam-105b chat call and one sarvam-prism call."""
import os
import sys
from pathlib import Path

from sarvamai import SarvamAI


def load_env(path=Path(__file__).resolve().parent.parent / ".env"):
    # Minimal .env reader so we don't need python-dotenv.
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip())


load_env()
key = os.environ.get("SARVAM_API_KEY")
if not key:
    sys.exit("SARVAM_API_KEY is empty. Paste it into .env first.")
client = SarvamAI(api_subscription_key=key)


def chat():
    r = client.chat.completions_v2(
        model="sarvam-105b",
        messages=[{"role": "user", "content": "In one short line, give a tip to save money on food delivery."}],
        max_tokens=1024,
    )
    choice = r.choices[0]
    text = (choice.message.content or "").strip()
    print("sarvam-105b:", text or f"(empty reply, finish_reason={choice.finish_reason})")


def prism():
    r = client.decisions.create(
        model="sarvam-prism",
        state="UPI payment of Rs 389 to ZOMATO at 11:52 pm.",
        questions={
            "category": {
                "type": "choice",
                "instructions": "What category is this payment?",
                "criteria": {
                    "food_delivery": "Food ordered online",
                    "groceries": "Groceries",
                    "transport": "Cabs, fuel, transit",
                    "other": "Anything else",
                },
            },
        },
    )
    a = r.answers["category"]
    print(f"sarvam-prism: category={a.choice} probabilities={a.probabilities}")


if __name__ == "__main__":
    which = sys.argv[1] if len(sys.argv) > 1 else "all"
    if which in ("chat", "all"):
        chat()
    if which in ("prism", "all"):
        prism()
