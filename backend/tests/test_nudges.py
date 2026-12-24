from app import nudges

FACTS = {"scope": "food delivery", "spent_week": 184000, "left_till_sunday": 26000, "weekly_limit": 120000,
         "month_target": 600000, "month_spent": 480000, "orders_week": 3, "next_order": 4, "streak_days": 1,
         "usual_minute": 21 * 60 + 30, "avg_food_order": 41000, "avg_grocery_order": 38000, "last_grocery": 64000,
         "last_bill": None, "near_limit": True}


def test_numbers_must_match_facts():
    assert nudges.numbers_ok("4th order this week. Your kitchen filed a missing person report.", FACTS)
    assert nudges.numbers_ok("₹260 left till Sunday. Make it a love story.", FACTS)
    assert nudges.numbers_ok("Usually you order at 9:30. Early today?", FACTS)
    assert not nudges.numbers_ok("5th order this week!", FACTS)
    assert not nudges.numbers_ok("₹300 left till Sunday.", FACTS)
    assert nudges.numbers_ok("No numbers here, just vibes.", FACTS)


def test_kannada_and_devanagari_digits_are_checked():
    assert nudges.numbers_ok("ಈ ವಾರದ ೪ನೇ ಆರ್ಡರ್", FACTS)      # Kannada 4
    assert not nudges.numbers_ok("इस हफ्ते ७ ऑर्डर", FACTS)      # Devanagari 7


def test_screen_drops_long_banned_and_repeated_lines():
    lines = ["4th order this week. Your kitchen misses you.",
             "This line is far too long to be a nudge because it keeps going and going on",
             "Careful, your belly is growing.",
             "₹999 left, go wild.",
             "1 orders this week, kitchen misses you."]
    recent = {nudges.norm_line("4th order this week. Your kitchen misses you.")}
    assert nudges.screen(lines, FACTS, set()) == ["4th order this week. Your kitchen misses you."]
    assert nudges.screen(lines, FACTS, recent) == []


def test_backup_lines_filled_by_code_for_every_language_and_moment():
    for lang in ("en", "hinglish", "kn"):
        for m in nudges.MOMENTS:
            lines = nudges.backup_lines(lang, m, FACTS, "12:40 am")
            assert lines, (lang, m)
            for s in lines:
                assert "{" not in s
                assert nudges.numbers_ok(s.replace("12:40", ""), FACTS), s
    assert len(nudges.BACKUP["en"]["order_again"]) == 5


def test_backup_lines_have_5_per_moment_and_are_short():
    for lang, moments in nudges.BACKUP.items():
        assert set(moments) == set(nudges.MOMENTS) | {"budget"}
        for m, lines in moments.items():
            assert len(lines) == 5
            for s in lines:
                assert len(s.split()) <= nudges.MAX_WORDS, s
                assert not nudges.BANNED.search(s), s


def test_pick_moment():
    calm = {**FACTS, "near_limit": False, "streak_days": 0}
    assert nudges.pick_moment(FACTS, "food", 20) == "near_limit"
    assert nudges.pick_moment(FACTS, "food", 0) == "late_night"   # the clock beats the budget
    assert nudges.pick_moment(calm, "food", 0) == "late_night"
    assert nudges.pick_moment(calm, "grocery", 18) == "grocery_run"
    assert nudges.pick_moment({**calm, "streak_days": 4}, "food", 19) == "good_streak"
    assert nudges.pick_moment(calm, "food", 19) == "order_again"


def test_ordinals():
    assert [nudges.ordinal(n) for n in (1, 2, 3, 4, 11, 12, 13, 21, 22)] == \
           ["1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"]


def test_late_night_lines_cannot_use_the_usual_time_as_now():
    late = {**FACTS, "_moment": "late_night", "now_minute": 40}
    assert not nudges.numbers_ok("It's 9:30 pm. The fridge misses you.", late)
    assert nudges.numbers_ok("It's 12:40 am. Hungry, or just awake?", late)
    assert nudges.numbers_ok("You usually order at 9:30.", FACTS)
