"""Télétravail: remote-work days by half-day against the Geneva 40 % threshold, in telework/telework.json.

    {"remote_days": [4, 5], "overrides": {"2026-03-02": {"am": "leave", "pm": ""}}}

`remote_days` are the weekdays worked from home by default (0 = Sunday … 6 = Saturday, as PersonalDashboard);
an override sets a half-day to "leave", "remote" or "office" ("" follows the default). Weekends and Geneva public
holidays are never worked. Unknown keys of the file are kept. The same rules are in Kotlin (telework/Telework.kt).
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from datetime import date, timedelta

PATH = "telework/telework.json"
HALF_STATES = ("leave", "remote", "office")
DEFAULT_REMOTE_DAYS = [4, 5]
THRESHOLD_PCT = 40.0


def easter(year: int) -> date:
    """Easter Sunday (Meeus/Jones/Butcher)."""
    a, b, c = year % 19, year // 100, year % 100
    d, e = b // 4, b % 4
    f = (b + 8) // 25
    g = (b - f + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i, k = c // 4, c % 4
    l_ = (32 + 2 * e + 2 * i - h - k) % 7
    m = (a + 11 * h + 22 * l_) // 451
    month = (h + l_ - 7 * m + 114) // 31
    day = (h + l_ - 7 * m + 114) % 31 + 1
    return date(year, month, day)


def jeune_genevois(year: int) -> date:
    """The Thursday after the first Sunday of September."""
    sep1 = date(year, 9, 1)
    until_sunday = (6 - sep1.weekday()) % 7
    return sep1 + timedelta(days=until_sunday + 4)


def geneva_holidays(year: int) -> list[tuple[date, str]]:
    e = easter(year)
    days = [
        (date(year, 1, 1), "Nouvel An"),
        (e - timedelta(days=2), "Vendredi saint"),
        (e, "Pâques"),
        (e + timedelta(days=1), "Lundi de Pâques"),
        (e + timedelta(days=39), "Ascension"),
        (e + timedelta(days=49), "Pentecôte"),
        (e + timedelta(days=50), "Lundi de Pentecôte"),
        (date(year, 8, 1), "Fête nationale"),
        (jeune_genevois(year), "Jeûne genevois"),
        (date(year, 12, 25), "Noël"),
        (date(year, 12, 31), "Restauration genevoise"),
    ]
    return sorted(days)


def js_weekday(d: date) -> int:
    """0 = Sunday … 6 = Saturday, the numbering of the file."""
    return (d.weekday() + 1) % 7


@dataclass
class Half:
    am: str = ""
    pm: str = ""


@dataclass
class Telework:
    remote_days: list[int] = field(default_factory=lambda: list(DEFAULT_REMOTE_DAYS))
    overrides: dict[str, Half] = field(default_factory=dict)
    extra: dict = field(default_factory=dict)

    @staticmethod
    def parse(data: dict | None) -> "Telework":
        if not data:
            return Telework()
        days = data.get("remote_days")
        remote = sorted({int(d) for d in days if isinstance(d, (int, float)) and 0 <= int(d) <= 6}) \
            if isinstance(days, list) else list(DEFAULT_REMOTE_DAYS)
        overrides: dict[str, Half] = {}
        raw = data.get("overrides")
        if isinstance(raw, dict):
            for key, value in raw.items():
                if not isinstance(value, dict):
                    continue
                am, pm = value.get("am") or "", value.get("pm") or ""
                am = am if am in HALF_STATES else ""
                pm = pm if pm in HALF_STATES else ""
                if am or pm:
                    overrides[str(key)] = Half(am, pm)
        extra = {k: v for k, v in data.items() if k not in ("remote_days", "overrides")}
        return Telework(remote, overrides, extra)

    def to_json(self) -> dict:
        return {**self.extra, "remote_days": sorted(self.remote_days),
                "overrides": {k: {"am": v.am, "pm": v.pm} for k, v in sorted(self.overrides.items())}}

    def apply(self, dates: list[str], am: str | None, pm: str | None) -> None:
        """Sets the halves of every date: None leaves a half as it is, "" follows the default, else the state."""
        for value in (am, pm):
            if value not in (None, "", *HALF_STATES):
                raise ValueError(f"état inconnu : {value}")
        for d in dates:
            date.fromisoformat(d)
            cur = self.overrides.get(d, Half())
            new = Half(cur.am if am is None else am, cur.pm if pm is None else pm)
            if new.am or new.pm:
                self.overrides[d] = new
            else:
                self.overrides.pop(d, None)


@dataclass
class Day:
    date: date
    weekend: bool
    holiday: str  # the holiday's name, "" on other days
    am: str  # effective state, "" when not worked (weekend, holiday)
    pm: str
    overridden: bool

    @property
    def workable(self) -> bool:
        return not self.weekend and not self.holiday


@dataclass
class YearSummary:
    year: int
    days: list[Day]
    worked: float  # days, by halves
    remote: float
    on_site: float
    leave: float
    remote_pct: float
    on_site_pct: float
    over_threshold: bool
    to_recover: float  # days to move on site to come back to the threshold


def compute_year(year: int, tw: Telework) -> YearSummary:
    holidays = {d: label for d, label in geneva_holidays(year)}
    remote_set = set(tw.remote_days)
    days: list[Day] = []
    worked = remote = leave = 0
    d = date(year, 1, 1)
    while d.year == year:
        weekend = d.weekday() >= 5
        holiday = holidays.get(d, "")
        ov = tw.overrides.get(d.isoformat())
        am = pm = ""
        if not weekend and not holiday:
            default = "remote" if js_weekday(d) in remote_set else "office"
            am = (ov.am if ov and ov.am else default)
            pm = (ov.pm if ov and ov.pm else default)
            for st in (am, pm):
                if st == "leave":
                    leave += 1
                else:
                    worked += 1
                    remote += st == "remote"
        days.append(Day(d, weekend, holiday, am, pm, ov is not None and not weekend and not holiday))
        d += timedelta(days=1)
    def pct(n: int) -> float:  # half up, as PersonalDashboard (Python's round() goes to even)
        return math.floor(n / worked * 10000 + 0.5) / 100 if worked else 0.0
    remote_pct, on_site_pct = pct(remote), pct(worked - remote)
    over = remote_pct > THRESHOLD_PCT
    to_recover = max(0, math.ceil(remote - THRESHOLD_PCT / 100 * worked)) / 2 if over else 0.0
    return YearSummary(year, days, worked / 2, remote / 2, (worked - remote) / 2, leave / 2, remote_pct, on_site_pct,
                       over, to_recover)
