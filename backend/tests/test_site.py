"""The launch page and its waitlist."""
import pytest
from fastapi.testclient import TestClient

from app import config, waitlist
from app.main import app

c = TestClient(app)


@pytest.fixture(autouse=True)
def fresh(tmp_path, monkeypatch):
    monkeypatch.setattr(config, "WAITLIST_DB", tmp_path / "w.db")
    monkeypatch.setattr(config, "WAITLIST_SAFE", True)
    monkeypatch.setattr(config, "ADMIN_PASSWORD", "open sesame")
    waitlist._tries.clear()


def join(email, **more):
    return c.post("/api/waitlist", json={"email": email, **more}).status_code


def emails():
    return [r.split(",")[0] for r in c.get("/waitlist.csv", auth=("me", "open sesame")).text.splitlines()[1:]]


def test_pages():
    page = c.get("/").text
    assert 'id="waitlist"' in page and "{{" not in page and "http://testserver/site/og.jpg" in page
    assert "/static/app.js" in c.get("/demo").text
    for path in ("site.js", "site.css", "vendor/three.module.min.js", "screens/shop.webp"):
        assert c.get("/site/" + path).status_code == 200


def test_join_once_in_any_case():
    assert join(" Asha.K+money@Gmail.com ") == join("asha.k+money@gmail.com") == 200
    assert emails() == ["asha.k+money@gmail.com"]


@pytest.mark.parametrize("bad", ["", "asha", "asha@gmail", "a b@gmail.com", "=cmd()@x.com", "a@b..com", "a@gmail.com\nb@gmail.com"])
def test_bad_addresses(bad):
    assert join(bad) == 422
    assert emails() == []


def test_bots_are_dropped():
    assert join("bot@spam.com", website="http://spam") == 200
    assert emails() == []


def test_too_many_tries():
    assert [join(f"p{i}@gmail.com") for i in range(11)] == [200] * 10 + [429]


def test_refuses_when_emails_would_be_lost(monkeypatch, tmp_path):
    monkeypatch.setattr(config, "WAITLIST_SAFE", False)
    assert join("a@gmail.com") == 503
    monkeypatch.setattr(config, "WAITLIST_SAFE", True)
    monkeypatch.setattr(config, "WAITLIST_DB", tmp_path / "missing" / "w.db")
    assert join("a@gmail.com") == 503


def test_export_needs_the_password(monkeypatch):
    assert c.get("/waitlist.csv").status_code == 401
    assert c.get("/waitlist.csv", auth=("me", "wrong")).status_code == 401
    monkeypatch.setattr(config, "ADMIN_PASSWORD", "")
    assert c.get("/waitlist.csv", auth=("me", "")).status_code == 404
