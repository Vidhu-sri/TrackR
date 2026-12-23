from datetime import datetime

from app import money
from app.money import IST


def at(*a):
    return datetime(*a, tzinfo=IST)


def test_month_start_is_first_at_midnight_not_time_of_day():
    s = money.month_start(at(2026, 12, 24, 17, 45, 12, 999))
    assert s == at(2026, 12, 1, 0, 0, 0, 0)


def test_month_start_on_the_first_itself():
    assert money.month_start(at(2026, 3, 1, 0, 0, 1)) == at(2026, 3, 1)


def test_month_start_converts_utc_to_ist_first():
    from datetime import timezone
    # 31 Dec 2026 20:00 UTC is already 1 Jan 2027 01:30 in India.
    s = money.month_start(datetime(2026, 12, 31, 20, 0, tzinfo=timezone.utc))
    assert s == at(2027, 1, 1)


def test_days_in_month_and_leap_year():
    assert money.days_in_month(at(2028, 2, 10)) == 29
    assert money.days_in_month(at(2026, 2, 10)) == 28
    assert money.days_in_month(at(2026, 12, 31)) == 31


def test_week_starts_monday_midnight():
    assert money.week_start(at(2026, 12, 24, 15)) == at(2026, 12, 21)  # Thursday -> Monday


def test_weekly_limit_spreads_what_is_left():
    # Target ₹30,000, spent ₹20,000 by 24 Dec: ₹10,000 over 8 days left (24..31) = ₹1,250/day.
    st = money.target_status(30000_00, 20000_00, at(2026, 12, 24, 10))
    assert st["days_left"] == 8
    assert st["remaining"] == 10000_00
    assert st["safe_per_day"] == 1250_00
    assert st["weekly_limit"] == 1250_00 * 7
    # Thursday -> Sunday is 4 days.
    assert st["left_till_sunday"] == 1250_00 * 4


def test_weekly_limit_shrinks_near_month_end():
    st = money.target_status(30000_00, 27000_00, at(2026, 12, 29, 10))  # 3 days left
    assert st["days_left"] == 3
    assert st["weekly_limit"] == 3000_00  # fewer than 7 days: the whole remainder


def test_over_target_gives_zero_not_negative():
    st = money.target_status(10000_00, 12000_00, at(2026, 12, 10))
    assert st["remaining"] == 0 and st["weekly_limit"] == 0 and st["safe_per_day"] == 0
    assert st["pct"] == 120.0


def test_forecast_is_run_rate():
    st = money.target_status(None, 10000_00, at(2026, 12, 10))
    assert st["forecast"] == 10000_00 * 31 // 10
    assert st["weekly_limit"] is None


def test_alert_levels():
    assert money.alert_levels(10000_00, 7999_00) == []
    assert money.alert_levels(10000_00, 8000_00) == [80]
    assert money.alert_levels(10000_00, 10000_00) == [80, 100]
    assert money.alert_levels(None, 10**9) == []


def test_suggest_target():
    assert money.suggest_target([]) is None
    # avg 25,000 -> 90% = 22,500 -> rounded down to ₹500 = 22,500
    assert money.suggest_target([24000_00, 26000_00, 0]) == 22500_00


def test_rupee_format_indian_grouping():
    assert money.rupees(123456789) == "12,34,567.89"
    assert money.rupees(250000) == "2,500"
    assert money.rupees(5000) == "50"
    assert money.rupees(-19000) == "-190"
