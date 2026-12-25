"""API tests with Sarvam switched off: every feature must fail clearly and let the user carry on by hand."""
import time

import pytest
from fastapi.testclient import TestClient

from app import config, sarvam


@pytest.fixture()
def client(monkeypatch):
    monkeypatch.setattr(config, "SARVAM_API_KEY", "")
    monkeypatch.setattr(sarvam, "_client", None)
    from app.main import app
    return TestClient(app)


def token(c):
    return {"X-TrackR-Token": c.post("/api/demo").json()["token"]}


def test_requires_a_token(client):
    assert client.get("/api/dashboard").status_code == 401
    assert client.get("/api/dashboard", headers={"X-TrackR-Token": "short"}).status_code == 401


def test_data_is_scoped_to_the_token(client):
    a, b = token(client), {"X-TrackR-Token": "b" * 40}
    assert client.get("/api/dashboard", headers=a).json()["count"] > 0
    assert client.get("/api/dashboard", headers=b).json()["count"] == 0


def test_payment_upload_dedupes_and_survives_sarvam_down(client):
    h = {"X-TrackR-Token": "p" * 40}
    p = {"amount_paise": 38900, "merchant": "ZOMATO", "ref_no": "612345678901", "paid_ms": int(time.time() * 1000)}
    r = client.post("/api/payments", headers=h, json={"payments": [p, p]}).json()
    assert r["added"] == 1 and r["duplicates"] == 1
    pays = client.get("/api/payments", headers=h).json()["payments"]
    assert pays[0]["needs_review"] == 1 and pays[0]["category"] == "other"   # asks with one tap instead
    client.put(f"/api/payments/{pays[0]['id']}", headers=h, json={"category": "food_delivery"})
    client.post("/api/payments", headers=h, json={"payments": [{**p, "ref_no": "612345678902"}]})
    pays = client.get("/api/payments", headers=h).json()["payments"]
    assert all(x["category"] == "food_delivery" for x in pays)               # remembered for the merchant


def test_sarvam_down_gives_clear_messages_and_fallbacks(client):
    h = token(client)
    r = client.post("/api/chat", headers=h, json={"messages": [{"role": "user", "content": "hi"}]})
    assert r.status_code == 503 and "carry on by hand" in r.json()["detail"]
    n = client.post("/api/nudge/preview", headers=h, json={"app": "zomato", "hour": 20}).json()
    assert n["source"] == "backup" and n["line"]
    s = client.post("/api/report/summary", headers=h, json={"period": "this_month"}).json()
    assert s["source"] == "code" and "₹" in s["summary"]
    b = client.post("/api/bills/sample", headers=h).json()
    assert b["status"] == "failed" and "by hand" in b["error"]


def test_manual_bill_split_adds_up(client):
    h = token(client)
    bill = {"merchant": "Cafe", "grand_total": 100000, "food_tax": 5000, "tip": 1000, "discount": 0,
            "items": [{"name": "Thali", "line_total": 60000, "label": "veg"},
                      {"name": "Beer", "line_total": 34000, "label": "alcohol"}]}
    b = client.post("/api/bills/manual", headers=h, json=bill).json()
    assert b["check"]["adds_up"]
    r = client.post(f"/api/bills/{b['id']}/split", headers=h, json={"people": [
        {"name": "A", "nonveg": False, "drinks": False}, {"name": "B", "nonveg": True, "drinks": True}]}).json()
    assert sum(s["total"] for s in r["shares"]) == 100000
    assert "WhatsApp" not in r["message"] and "₹" in r["message"]


def test_bill_that_does_not_add_up_flags_fields(client):
    h = token(client)
    bill = {"merchant": "X", "grand_total": 99900, "items": [{"name": "A", "line_total": 50000}]}
    b = client.post("/api/bills/manual", headers=h, json=bill).json()
    assert not b["check"]["adds_up"] and "grand_total" in b["doubtful"]


def test_report_totals_agree(client):
    h = token(client)
    r = client.get("/api/report?period=this_month", headers=h).json()
    assert r["total"] == r["mapped"] + r["online"] + r["unmapped"]
    assert sum(s["amount"] for s in r["pie_category"]) == r["total"]


def test_delete_my_data(client):
    h = token(client)
    assert client.delete("/api/me", headers=h).json()["deleted"]
    assert client.get("/api/dashboard", headers=h).json()["count"] == 0


def test_upi_app_gets_a_budget_line_without_sarvam(client):
    h = token(client)
    n = client.post("/api/nudge/preview", headers=h, json={"app": "gpay", "hour": 0}).json()
    assert n["moment"] == "budget" and n["source"] == "backup" and n["scope"] == "all spending"
    assert "{" not in n["line"] and n["spent_week"].startswith("₹")
    assert client.post("/api/nudge/event", headers=h, json={"line": n["line"], "moment": "budget", "app": "gpay",
                                                          "action": "not_today"}).json()["saved"] == 0
