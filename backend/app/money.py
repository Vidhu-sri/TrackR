"""Pure money and calendar maths. No I/O, no models. Amounts are integer paise."""
from datetime import datetime, timedelta, timezone

IST = timezone(timedelta(hours=5, minutes=30))  # India has no DST, so a fixed offset is exact.


def to_ist(ms: int) -> datetime:
    return datetime.fromtimestamp(ms / 1000, IST)


def to_ms(dt: datetime) -> int:
    return int(dt.timestamp() * 1000)


def month_start(now: datetime) -> datetime:
    """1st of the month at 00:00:00.000 IST, never the current time of day."""
    return now.astimezone(IST).replace(day=1, hour=0, minute=0, second=0, microsecond=0)


def next_month_start(now: datetime) -> datetime:
    s = month_start(now)
    return (s + timedelta(days=32)).replace(day=1)


def days_in_month(now: datetime) -> int:
    return (next_month_start(now) - month_start(now)).days


def week_start(now: datetime) -> datetime:
    """Monday 00:00 IST."""
    d = now.astimezone(IST).replace(hour=0, minute=0, second=0, microsecond=0)
    return d - timedelta(days=d.weekday())


def rupees(paise: int) -> str:
    """Indian grouping, no decimals unless needed: 123456 paise -> '1,234.56', 250000 -> '2,500'."""
    neg = paise < 0
    paise = abs(int(paise))
    r, p = divmod(paise, 100)
    s = str(r)
    if len(s) > 3:
        head, tail = s[:-3], s[-3:]
        groups = []
        while len(head) > 2:
            groups.insert(0, head[-2:])
            head = head[:-2]
        if head:
            groups.insert(0, head)
        s = ",".join(groups + [tail])
    out = s + (f".{p:02d}" if p else "")
    return ("-" if neg else "") + out


def target_status(target: int | None, spent_month: int, now: datetime) -> dict:
    """Everything the dashboard and nudges need about the monthly target.

    weekly_limit = (target - spent) / days_left * min(7, days_left)
    left_till_sunday = same daily rate * days from today to Sunday (capped at month end)
    """
    now = now.astimezone(IST)
    dim = days_in_month(now)
    day = now.day
    days_left = dim - day + 1                     # today counts as a spending day
    elapsed_days = day                            # including today
    forecast = spent_month * dim // elapsed_days  # simple run-rate projection
    out = {
        "target": target,
        "spent": spent_month,
        "days_left": days_left,
        "days_in_month": dim,
        "forecast": forecast,
    }
    if not target:
        out.update(remaining=None, safe_per_day=None, weekly_limit=None, left_till_sunday=None,
                   pct=None, forecast_over=None)
        return out
    remaining = max(0, target - spent_month)
    week_days = min(7, days_left)
    days_to_sunday = min(7 - now.weekday(), days_left)
    out.update(
        remaining=remaining,
        safe_per_day=remaining // days_left,
        weekly_limit=remaining * week_days // days_left,
        left_till_sunday=remaining * days_to_sunday // days_left,
        pct=round(100 * spent_month / target, 1),
        forecast_over=max(0, forecast - target),
    )
    return out


def alert_levels(target: int | None, spent: int) -> list[int]:
    """Which of the 80% / 100% thresholds have been crossed."""
    if not target:
        return []
    return [lvl for lvl in (80, 100) if spent * 100 >= target * lvl]


def suggest_target(monthly_totals: list[int]) -> int | None:
    """Suggest 90% of the average of past full months, rounded down to the nearest ₹500."""
    totals = [t for t in monthly_totals if t > 0]
    if not totals:
        return None
    avg = sum(totals) // len(totals)
    step = 500_00
    return max(step, (avg * 9 // 10) // step * step)
