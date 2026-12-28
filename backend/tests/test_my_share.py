"""After a split, only your share of the payment counts as spending."""
import pytest
from fastapi.testclient import TestClient

from app import db
from app.split import my_share

T = db.now_ms()


@pytest.fixture()
def c():
    from app.main import app
    t = TestClient(app)
    t.headers["X-TrackR-Token"] = "share-" + str(db.now_ms()) + "x" * 40
    return t


def spent(c):
    return sum(p["amount"] for p in c.get("/api/payments?period=last_30_days").json()["payments"])


ITEMS = [{"name": "Dal", "line_total": 160000, "label": "veg"}, {"name": "Chicken", "line_total": 120000, "label": "nonveg"},
         {"name": "Beer", "line_total": 200000, "label": "alcohol"}]
PEOPLE = [{"name": "Me", "nonveg": False, "drinks": False}, {"name": "A", "nonveg": True, "drinks": True},
          {"name": "B", "nonveg": False, "drinks": True}, {"name": "C", "nonveg": True, "drinks": False}]


def dinner(c, link=True):
    pay = {"amount_paise": 480000, "merchant": "Toit", "paid_ms": T}
    assert c.post("/api/payments", json={"source": "manual", "payments": [pay]}).json()["added"] == 1
    pid = c.get("/api/payments?period=last_30_days").json()["payments"][0]["id"]
    bid = c.post("/api/bills/manual", json={"merchant": "Toit", "grand_total": 480000, "items": ITEMS}).json()["id"]
    if link:
        c.post(f"/api/bills/{bid}/match", json={"payment_id": pid})
    return pid, bid


def test_only_my_share_counts_and_can_be_undone(c):
    _, bid = dinner(c)
    assert spent(c) == 480000
    r = c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE}).json()
    assert r["counted"] == {"paid": 480000, "mine": 40000} and spent(c) == 40000
    assert c.get("/api/dashboard").json()["status"]["spent"] in (40000, 0)      # 0 only if the month just turned
    c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE})                    # splitting again doesn't shrink it twice
    assert spent(c) == 40000
    c.post(f"/api/bills/{bid}/count", json={"mine": False})
    assert spent(c) == 480000
    assert c.post(f"/api/bills/{bid}/count", json={"mine": True}).json()["counted"]["mine"] == 40000


def test_linking_after_the_split_and_unlinking(c):
    pid, bid = dinner(c, link=False)
    assert c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE}).json()["counted"] is None and spent(c) == 480000
    assert c.post(f"/api/bills/{bid}/match", json={"payment_id": pid}).json()["counted"]["mine"] == 40000
    c.post(f"/api/bills/{bid}/match", json={"payment_id": None})
    assert spent(c) == 480000


def test_editing_the_bill_counts_it_in_full_until_split_again(c):
    _, bid = dinner(c)
    c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE})
    c.put(f"/api/bills/{bid}", json={"merchant": "Toit", "grand_total": 480000, "items": ITEMS})
    assert spent(c) == 480000


def test_the_same_payment_is_still_a_duplicate_after_a_split(c):
    _, bid = dinner(c)
    c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE})
    again = {"amount_paise": 480000, "merchant": "Toit", "paid_ms": T + 1000}
    assert c.post("/api/payments", json={"source": "manual", "payments": [again]}).json()["duplicates"] == 1


def test_nobody_called_me_changes_nothing(c):
    _, bid = dinner(c)
    r = c.post(f"/api/bills/{bid}/split", json={"people": [{"name": "X"}, {"name": "Y"}]}).json()
    assert r["counted"] is None and spent(c) == 480000


def test_someone_elses_bill_is_out_of_reach(c):
    _, bid = dinner(c)
    c.post(f"/api/bills/{bid}/split", json={"people": PEOPLE})
    mine = c.headers["X-TrackR-Token"]
    c.headers["X-TrackR-Token"] = "stranger" * 8
    c.post(f"/api/bills/{bid}/count", json={"mine": False})
    c.headers["X-TrackR-Token"] = mine
    assert spent(c) == 40000


def test_my_share_scales_with_a_tip_on_top():
    s = [{"name": " me ", "total": 40000}, {"name": "A", "total": 440000}]
    assert my_share(s, 480000, 480000) == 40000
    assert my_share(s, 528000, 480000) == 44000
    assert my_share([{"name": "A", "total": 1}], 1, 1) is None and my_share(s, 480000, 0) is None
