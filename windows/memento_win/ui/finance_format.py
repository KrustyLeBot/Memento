"""Amounts of the Portfolio and Télétravail screens, French style (same output as the phone's Fmt)."""
from __future__ import annotations

import math

HIDDEN = "••••"
NBSP = " "  # narrow no-break space, the French thousands separator


def num(v: float, decimals: int, keep_zeros: bool = False) -> str:
    text = f"{abs(v):,.{decimals}f}"
    if decimals and not keep_zeros:
        text = text.rstrip("0").rstrip(".")
    text = text.replace(",", NBSP).replace(".", ",")
    return ("-" if v < 0 and text.strip("0,") else "") + text


def eur(v: float, hidden: bool = False, decimals: int = 0) -> str:
    if hidden:
        return HIDDEN
    if decimals == 0 and abs(v) < 0.5:
        v = 0.0
    return num(v, decimals, keep_zeros=True) + " €"


def signed_eur(v: float, hidden: bool = False) -> str:
    if hidden:
        return HIDDEN
    return ("+" if v > 0 else "") + eur(v)


def compact_eur(v: float) -> str:
    """Axis labels: 1,2 M€, 350 k€, 900 €."""
    a = abs(v)
    if a >= 1e6:
        return num(v / 1e6, 0 if a >= 1e7 else 1) + " M€"
    if a >= 1e3:
        return num(v / 1e3, 0 if a >= 1e4 else 1) + " k€"
    return num(v, 0) + " €"


def shares(v: float, hidden: bool = False) -> str:
    return "••" if hidden else num(v, 6)


def pct(v: float | None, signed: bool = True) -> str:
    if v is None or math.isnan(v) or math.isinf(v):
        return "—"
    return ("+" if signed and v > 0 else "") + num(v, 2, keep_zeros=True) + " %"


def rate(v: float) -> str:
    return num(v, 2) + " %/an"


def days(v: float) -> str:
    return str(int(v)) if v == math.floor(v) else num(v, 1)


def parse(text: str) -> float | None:
    """A number typed by the user, comma or point, spaces ignored."""
    cleaned = "".join(text.split()).replace(NBSP, "").replace(" ", "").replace(",", ".")
    try:
        return float(cleaned) if cleaned else None
    except ValueError:
        return None
