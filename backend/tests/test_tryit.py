"""The website's "Try it" page: stateless buy and label calls, and a bill split with no demo data."""
from types import SimpleNamespace as NS

import pytest
from fastapi.testclient import TestClient

from app import sarvam
from app.main import app

c = TestClient(app)


@pytest.fixture
def ai(monkeypatch):
    seen = NS(why="It fits what is left. Enjoy it.")

    def decide(state, questions):
        seen.state, seen.questions = state, questions
        if "verdict" in questions:
            keys = list(questions["verdict"]["criteria"])
            return {"verdict": NS(choice=keys[0], probabilities={k: 1 / len(keys) for k in keys})}
        return {"online": NS(noul=0.1), "impulse": NS(score=1), "category": NS(choice="dining_out", probabilities={"dining_out": 0.9})}

    monkeypatch.setattr(sarvam, "decide", decide)
    monkeypatch.setattr(sarvam, "chat_text", lambda *a, **k: seen.why)
    return seen


def buy(**k):
    return c.post("/api/try/buy", json={"item": "Headphones", "price": 8999, "left": 12000, **k})


def test_page_loads():
    assert "/site/try.js" in c.get("/app").text and "/site/try.js" in c.get("/try").text
    page = c.get("/app").text
    assert "{{" not in page and "/static/app.css?v=" in page
    assert c.get("/static/app.css").headers["cache-control"] == "no-cache"
    assert c.get("/site/try.js").status_code == c.get("/site/try.css").status_code == 200


def test_buy_does_the_maths_in_code(ai):
    r = buy().json()
    assert r["why"] == ai.why
    assert r["facts"]["left_after_buying"] == "₹3,001" and r["facts"]["price_as_percent_of_what_is_left"] == "75%"


def test_never_says_buy_when_it_costs_more_than_what_is_left(ai):
    r = buy(left=5000).json()
    assert set(r["probabilities"]) == {"wait", "skip"} and r["facts"]["short_by"] == "₹3,999"
    assert buy(left=0).status_code == 200


def test_an_invented_number_is_never_shown(ai):
    ai.why = "You would save ₹777 by waiting."
    assert "777" not in buy().json()["why"]


@pytest.mark.parametrize("bad", [{"price": 0}, {"price": -5}, {"left": -1}, {"item": " "}, {"item": ""}])
def test_buy_checks_input(ai, bad):
    assert buy(**bad).status_code == 422


def test_label(ai):
    assert c.post("/api/try/label", json={"what": "Chai", "amount": 40}).json() == {"category": "Dining out", "sure": 0.9}


def test_without_a_key_it_says_so(monkeypatch):
    def down(*a, **k):
        raise sarvam.SarvamError("AI is off")
    monkeypatch.setattr(sarvam, "decide", down)
    assert buy().status_code == 503 and buy().json()["detail"] == "AI is off"


def test_typed_bill_splits_for_a_visitor_with_no_payments():
    h = {"X-TrackR-Token": "a" * 48}
    b = c.post("/api/bills/manual", headers=h, json={"merchant": None, "grand_total": 30000, "items": [
        {"name": "Dal", "line_total": 10000, "label": "veg"}, {"name": "Beer", "line_total": 20000, "label": "alcohol"}]}).json()
    r = c.post(f"/api/bills/{b['id']}/split", headers=h, json={"people": [{"name": "Me", "drinks": True}, {"name": "Rahul"}]}).json()
    assert [s["total"] for s in r["shares"]] == [25000, 5000]
    assert c.get("/api/dashboard", headers=h).json()["count"] == 0
