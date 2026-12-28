"""Fair bill split. Pure code, integer paise, shares always sum exactly to the grand total."""


def allocate(total: int, weights: list[float], rotate: int = 0) -> list[int]:
    """Split `total` paise in proportion to `weights` with the largest-remainder method.

    Sum of the result == total, always. Zero weights everywhere means an equal split.
    Negative totals (discounts) are handled by allocating the magnitude.
    `rotate` moves who wins ties, so leftover paise don't always land on the first person.
    """
    n = len(weights)
    if n == 0:
        return []
    if total < 0:
        return [-x for x in allocate(-total, weights, rotate)]
    if sum(weights) <= 0:
        weights = [1] * n
    wsum = sum(weights)
    exact = [total * w / wsum for w in weights]
    base = [int(x) for x in exact]
    left = total - sum(base)
    order = sorted(range(n), key=lambda i: (round(exact[i] - base[i], 9), -((i - rotate) % n)), reverse=True)
    for i in order[:left]:
        base[i] += 1
    return base


def eligible(label: str, people: list[dict]) -> list[int]:
    idx = list(range(len(people)))
    if label == "nonveg":
        sel = [i for i in idx if people[i].get("nonveg")]
    elif label == "alcohol":
        sel = [i for i in idx if people[i].get("drinks")]
    else:  # veg and shared go to everyone
        sel = idx
    return sel or idx  # nobody matches: fall back to everyone rather than lose money


def split_bill(people: list[dict], items: list[dict], bill: dict) -> dict:
    """people: [{name, nonveg, drinks}]; items: [{name, line_total, label}] (paise);
    bill: discount, delivery_fee, other_fees, food_tax, alcohol_tax, tip, grand_total (paise).
    """
    if not people:
        raise ValueError("Add at least one person")
    n = len(people)
    food = [0] * n
    alcohol = [0] * n
    lines = [[] for _ in range(n)]
    for k, it in enumerate(items):
        who = eligible(it.get("label") or "shared", people)
        parts = allocate(int(it["line_total"]), [1] * len(who), rotate=k)
        for i, amt in zip(who, parts):
            (alcohol if it.get("label") == "alcohol" else food)[i] += amt
            lines[i].append({"name": it["name"], "amount": amt, "shared_by": len(who)})
    items_sub = [f + a for f, a in zip(food, alcohol)]

    g = lambda k: int(bill.get(k) or 0)
    fees = allocate(g("delivery_fee") + g("other_fees"), items_sub)
    tip = allocate(g("tip"), items_sub)
    discount = allocate(-g("discount"), items_sub)
    food_tax = allocate(g("food_tax"), food if sum(food) else items_sub)
    alcohol_tax = allocate(g("alcohol_tax"), alcohol if sum(alcohol) else items_sub)

    computed = sum(items_sub) + g("delivery_fee") + g("other_fees") + g("tip") - g("discount") \
        + g("food_tax") + g("alcohol_tax")
    grand = int(bill["grand_total"]) if bill.get("grand_total") is not None else computed
    adjustment = allocate(grand - computed, items_sub)  # round-off or anything not itemised

    shares = []
    for i, p in enumerate(people):
        total = items_sub[i] + fees[i] + tip[i] + discount[i] + food_tax[i] + alcohol_tax[i] + adjustment[i]
        shares.append({
            "name": p["name"],
            "items": items_sub[i],
            "fees": fees[i],
            "tip": tip[i],
            "discount": discount[i],
            "food_tax": food_tax[i],
            "alcohol_tax": alcohol_tax[i],
            "adjustment": adjustment[i],
            "total": total,
            "lines": lines[i],
        })
    assert sum(s["total"] for s in shares) == grand
    return {"shares": shares, "grand_total": grand, "unexplained": grand - computed}


def my_share(shares: list[dict], paid: int, grand: int) -> int | None:
    """What "Me" really spent out of a payment. If the payment differs a little from the bill (a tip, a round-off),
    the difference is shared in proportion. None when nobody is called Me."""
    mine = next((s["total"] for s in shares if s["name"].strip().lower() == "me"), None)
    if mine is None or grand <= 0:
        return None
    return max(0, min(paid, (2 * paid * mine + grand) // (2 * grand)))  # rounded to the nearest paisa


def whatsapp_message(merchant: str, result: dict, fmt) -> str:
    out = [f"*{merchant or 'Bill'}* split (via TrackR)", ""]
    for s in result["shares"]:
        out.append(f"{s['name']}: ₹{fmt(s['total'])}")
    out += ["", f"Total: ₹{fmt(result['grand_total'])}",
            "Split by what each person ate and drank. Taxes, fees and tip shared fairly."]
    return "\n".join(out)
