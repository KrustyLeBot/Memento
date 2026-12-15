"""Amortised loans of the portfolio (asset type "dette"): monthly payment and capital still owed.
The same formulas as PersonalDashboard and as the Kotlin side (portfolio/Finance.kt)."""
from __future__ import annotations

import math
from datetime import date


def round2(v: float) -> float:
    """Half away from zero, as the old backend, so amounts match it to the cent."""
    return math.copysign(math.floor(abs(v) * 100 + 0.5), v) / 100


def monthly_payment(borrowed: float, taeg_pct: float, months: int) -> float:
    if months <= 0:
        return 0.0
    r = taeg_pct / 12 / 100
    if r == 0:
        return borrowed / months
    return borrowed * r / (1 - (1 + r) ** -months)


def remaining_capital(start: date, months: int, taeg_pct: float, borrowed: float, as_of: date) -> float:
    """Principal still owed on `as_of`. Payments fall on the 1st of each month from the month after `start`."""
    r = taeg_pct / 12 / 100
    m = monthly_payment(borrowed, taeg_pct, months)
    first = date(start.year + (start.month // 12), start.month % 12 + 1, 1)
    if as_of < first:
        return borrowed
    paid = (as_of.year - first.year) * 12 + (as_of.month - first.month) + 1
    if paid >= months:
        return 0.0
    if r == 0:
        return max(0.0, borrowed - m * paid)
    remaining = borrowed * (1 + r) ** paid - m * ((1 + r) ** paid - 1) / r
    return max(0.0, round2(remaining))


def add_years(d: date, years: int) -> date:
    try:
        return d.replace(year=d.year + years)
    except ValueError:  # 29 February
        return d.replace(year=d.year + years, day=28)
