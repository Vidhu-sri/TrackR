"""Spend map report: cluster nearby in-person payments, and keep map + pie + total in agreement.

total == sum(cluster totals) + online + unmapped, always.
"""
import math

PIE_MAX = 6
CLUSTER_RADIUS_M = 250


def haversine_m(a, b):
    lat1, lon1, lat2, lon2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 2 * 6371000 * math.asin(math.sqrt(h))


def split_kinds(payments):
    online, mapped, unmapped = [], [], []
    for p in payments:
        if p.get("is_online"):
            online.append(p)
        elif p.get("lat") is not None and p.get("lon") is not None:
            mapped.append(p)
        else:
            unmapped.append(p)
    return online, mapped, unmapped


def cluster(mapped, radius=CLUSTER_RADIUS_M):
    """Greedy clustering: biggest payments seed pins; centroid weighted by amount."""
    clusters = []
    for p in sorted(mapped, key=lambda x: -x["amount"]):
        best = None
        for c in clusters:
            d = haversine_m((p["lat"], p["lon"]), (c["lat"], c["lon"]))
            if d <= radius and (best is None or d < best[0]):
                best = (d, c)
        if best:
            c = best[1]
            c["payments"].append(p)
            w = sum(x["amount"] for x in c["payments"]) or 1
            c["lat"] = sum(x["lat"] * x["amount"] for x in c["payments"]) / w
            c["lon"] = sum(x["lon"] * x["amount"] for x in c["payments"]) / w
        else:
            clusters.append({"lat": p["lat"], "lon": p["lon"], "payments": [p]})
    out = []
    for i, c in enumerate(clusters):
        pays = sorted(c["payments"], key=lambda x: -x["paid_ms"])
        total = sum(x["amount"] for x in pays)
        # Pin name: the merchant with most money there; area: the most common place.
        names = [x["merchant"] for x in pays]
        name = max(set(names), key=lambda n: sum(x["amount"] for x in pays if x["merchant"] == n))
        areas = [x["place"] for x in pays if x.get("place")]
        area = max(set(areas), key=areas.count) if areas else None
        out.append({
            "id": i, "lat": round(c["lat"], 6), "lon": round(c["lon"], 6), "name": name, "area": area,
            "total": total, "visits": len(pays), "average": total // len(pays),
            "payments": [{"id": x["id"], "merchant": x["merchant"], "amount": x["amount"], "paid_ms": x["paid_ms"],
                          "category": x.get("category")} for x in pays],
        })
    return sorted(out, key=lambda c: -c["total"])


def pie(slices: list[tuple[str, int]], total: int, max_slices=PIE_MAX, keep=()) -> list[dict]:
    """At most 6 slices; the rest become 'Other'. Keys in `keep` always get their own slice.
    Each slice has ₹ and %."""
    slices = sorted([s for s in slices if s[1] > 0], key=lambda s: -s[1])
    if len(slices) > max_slices:
        kept = [s for s in slices if s[0] in keep]
        rest = [s for s in slices if s[0] not in keep]
        room = max_slices - len(kept) - 1
        head, tail = kept + rest[:room], rest[room:]
        other = sum(v for _, v in tail)
        # Merge into an existing "other" key if the head already has one.
        head = [s for s in head if s[0] != "other"] + [("other", other + sum(v for k, v in head if k == "other"))]
        slices = sorted(head, key=lambda s: -s[1])
    return [{"key": k, "amount": v, "pct": round(100 * v / total, 1) if total else 0} for k, v in slices]


def report(payments: list[dict]) -> dict:
    online, mapped, unmapped = split_kinds(payments)
    clusters = cluster(mapped)
    total = sum(p["amount"] for p in payments)
    online_t = sum(p["amount"] for p in online)
    unmapped_t = sum(p["amount"] for p in unmapped)
    mapped_t = sum(c["total"] for c in clusters)
    by_cat = {}
    for p in payments:
        by_cat[p.get("category") or "other"] = by_cat.get(p.get("category") or "other", 0) + p["amount"]
    places = [(f"pin:{c['id']}", c["total"]) for c in clusters] + [("online", online_t), ("unmapped", unmapped_t)]
    return {
        "total": total,
        "mapped": mapped_t,
        "online": online_t,
        "unmapped": unmapped_t,
        "counts": {"online": len(online), "mapped": len(mapped), "unmapped": len(unmapped)},
        "clusters": clusters,
        "pie_category": pie(list(by_cat.items()), total),
        "pie_place": pie(places, total, keep=("online", "unmapped")),
        "ranked_places": [{"id": c["id"], "name": c["name"], "total": c["total"], "visits": c["visits"]}
                          for c in clusters],
        "unmapped_payments": [{"id": p["id"], "merchant": p["merchant"], "amount": p["amount"],
                               "paid_ms": p["paid_ms"]} for p in sorted(unmapped, key=lambda x: -x["paid_ms"])[:20]],
    }
