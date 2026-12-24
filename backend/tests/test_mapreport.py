import random

from app import mapreport


def pay(i, amount, lat=None, lon=None, online=0, cat="dining_out", place=None):
    return {"id": i, "amount": amount, "lat": lat, "lon": lon, "is_online": online, "category": cat,
            "merchant": place or f"m{i}", "place": place, "paid_ms": 1_700_000_000_000 + i}


def test_totals_agree_map_pie_and_overall():
    rnd = random.Random(3)
    cats = ["food_delivery", "groceries", "dining_out", "shopping", "transport", "bills", "health", "other"]
    ps = []
    for i in range(400):
        kind = rnd.random()
        if kind < .4:
            ps.append(pay(i, rnd.randint(100, 90000), online=1, cat=rnd.choice(cats)))
        elif kind < .85:
            ps.append(pay(i, rnd.randint(100, 90000), 12.9 + rnd.random() / 20, 77.6 + rnd.random() / 20,
                          cat=rnd.choice(cats)))
        else:
            ps.append(pay(i, rnd.randint(100, 90000), cat=rnd.choice(cats)))
    r = mapreport.report(ps)
    total = sum(p["amount"] for p in ps)
    assert r["total"] == total
    assert r["mapped"] + r["online"] + r["unmapped"] == total
    assert sum(c["total"] for c in r["clusters"]) == r["mapped"]
    assert sum(s["amount"] for s in r["pie_category"]) == total
    assert sum(s["amount"] for s in r["pie_place"]) == total
    assert len(r["pie_category"]) <= 6 and len(r["pie_place"]) <= 6
    assert abs(sum(s["pct"] for s in r["pie_category"]) - 100) < 0.5


def test_nearby_payments_share_one_pin_far_ones_do_not():
    ps = [pay(1, 10000, 12.9116, 77.6389, place="Darshini"), pay(2, 5000, 12.9118, 77.6391, place="Darshini"),
          pay(3, 20000, 12.9719, 77.6412, place="Indiranagar bar")]
    r = mapreport.report(ps)
    assert len(r["clusters"]) == 2
    big = next(c for c in r["clusters"] if c["name"] == "Darshini")
    assert big["visits"] == 2 and big["total"] == 15000 and big["average"] == 7500


def test_online_payments_never_on_the_map_even_with_location():
    r = mapreport.report([pay(1, 999, 12.9, 77.6, online=1)])
    assert r["clusters"] == [] and r["online"] == 999


def test_pie_other_bucket():
    s = mapreport.pie([(str(i), 100 - i) for i in range(10)], 955)
    assert len(s) == 6 and any(x["key"] == "other" for x in s)
    assert sum(x["amount"] for x in s) == 955


def test_place_pie_keeps_online_and_unmapped_separate():
    ps = [pay(i, 1000 * (i + 1), 12.9 + i / 50, 77.6, place=f"P{i}") for i in range(8)]
    ps += [pay(100, 50, online=1), pay(101, 40)]  # tiny online and unmapped amounts
    r = mapreport.report(ps)
    keys = [s["key"] for s in r["pie_place"]]
    assert "online" in keys and "unmapped" in keys and "other" in keys and len(keys) == 6
    assert sum(s["amount"] for s in r["pie_place"]) == r["total"]
