import random

import pytest

from app.split import allocate, split_bill

PEOPLE = [
    {"name": "Asha", "nonveg": False, "drinks": False},
    {"name": "Ben", "nonveg": True, "drinks": True},
    {"name": "Chitra", "nonveg": True, "drinks": False},
]
ITEMS = [  # the sample bill
    {"name": "Paneer Tikka", "line_total": 32000, "label": "veg"},
    {"name": "Chicken Ghee Roast", "line_total": 42000, "label": "nonveg"},
    {"name": "Dal Makhani", "line_total": 28000, "label": "veg"},
    {"name": "Butter Naan", "line_total": 24000, "label": "shared"},
    {"name": "Mutton Biryani", "line_total": 45000, "label": "nonveg"},
    {"name": "Fresh Lime Soda", "line_total": 18000, "label": "veg"},
    {"name": "Kingfisher Pint", "line_total": 75000, "label": "alcohol"},
]
BILL = {"discount": 19000, "delivery_fee": 0, "other_fees": 6000, "food_tax": 8500, "alcohol_tax": 15000,
        "tip": 10000, "grand_total": 284500}


def test_allocate_sums_exactly_and_is_fair():
    assert allocate(100, [1, 1, 1]) == [34, 33, 33]
    assert sum(allocate(1001, [3, 5, 0, 2])) == 1001
    assert allocate(-100, [1, 1, 1]) == [-34, -33, -33]
    assert allocate(10, [0, 0]) == [5, 5]


def test_sample_bill_shares_add_up_exactly():
    r = split_bill(PEOPLE, ITEMS, BILL)
    assert sum(s["total"] for s in r["shares"]) == 284500
    assert r["unexplained"] == 0


def test_veg_person_pays_no_meat_and_non_drinker_no_alcohol():
    r = split_bill(PEOPLE, ITEMS, BILL)
    asha, ben, chitra = r["shares"]
    names = lambda s: {l["name"] for l in s["lines"]}
    assert "Chicken Ghee Roast" not in names(asha) and "Kingfisher Pint" not in names(asha)
    assert "Kingfisher Pint" not in names(chitra)
    assert asha["alcohol_tax"] == 0 and chitra["alcohol_tax"] == 0
    assert ben["alcohol_tax"] == 15000  # only drinker pays all liquor VAT
    # Veg items (320+280+180) + naan (240) split 3 ways = 340 each for Asha.
    assert asha["items"] == 34000
    # Ben: 340 veg/shared + half of meat (870/2 = 435) + all beer 750.
    assert ben["items"] == 34000 + 43500 + 75000


def test_tax_fees_tip_discount_proportional_to_items():
    r = split_bill(PEOPLE, ITEMS, BILL)
    s = r["shares"]
    assert sum(x["fees"] for x in s) == 6000
    assert sum(x["tip"] for x in s) == 10000
    assert sum(x["discount"] for x in s) == -19000
    assert sum(x["food_tax"] for x in s) == 8500
    # More items -> bigger share of the tip.
    assert s[1]["tip"] > s[2]["tip"] > s[0]["tip"]


def test_nobody_matches_label_falls_back_to_everyone():
    people = [{"name": "A", "nonveg": False, "drinks": False}, {"name": "B", "nonveg": False, "drinks": False}]
    r = split_bill(people, [{"name": "Beer", "line_total": 1001, "label": "alcohol"}],
                   {"alcohol_tax": 333, "grand_total": 1334})
    a, b = [s["total"] for s in r["shares"]]
    assert a + b == 1334 and abs(a - b) <= 2


def test_leftover_paise_rotate_between_people():
    items = [{"name": f"i{k}", "line_total": 100, "label": "veg"} for k in range(3)]
    r = split_bill(PEOPLE, items, {"grand_total": 300})
    assert [s["total"] for s in r["shares"]] == [100, 100, 100]


def test_round_off_goes_into_adjustment():
    r = split_bill(PEOPLE, ITEMS, {**BILL, "grand_total": 284450})  # bill rounded down 50 paise
    assert sum(s["total"] for s in r["shares"]) == 284450
    assert r["unexplained"] == -50


def test_random_bills_always_add_up():
    rnd = random.Random(1)
    for _ in range(300):
        people = [{"name": str(i), "nonveg": rnd.random() < .6, "drinks": rnd.random() < .4}
                  for i in range(rnd.randint(1, 7))]
        items = [{"name": f"i{j}", "line_total": rnd.randint(1, 90000),
                  "label": rnd.choice(["veg", "nonveg", "alcohol", "shared"])} for j in range(rnd.randint(1, 12))]
        bill = {k: rnd.randint(0, 5000) for k in ("discount", "delivery_fee", "other_fees", "food_tax",
                                                  "alcohol_tax", "tip")}
        bill["grand_total"] = sum(i["line_total"] for i in items) + rnd.randint(0, 20000)
        r = split_bill(people, items, bill)
        assert sum(s["total"] for s in r["shares"]) == bill["grand_total"]


def test_needs_people():
    with pytest.raises(ValueError):
        split_bill([], ITEMS, BILL)
