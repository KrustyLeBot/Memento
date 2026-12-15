"""Charts of the Portfolio module, painted with QPainter (no chart library): a donut, the projection's lines and the
stock-market history (wheel to zoom, drag to pan, hover to read a date). Colours and rules match the phone's."""
from __future__ import annotations

import math

from PySide6.QtCore import QPointF, QRectF, Qt, Signal
from PySide6.QtGui import QBrush, QColor, QFont, QLinearGradient, QPainter, QPainterPath, QPen
from PySide6.QtWidgets import QSizePolicy, QWidget

from . import theme

PALETTE = ["#4C7BD9", "#2E9E78", "#E0882A", "#9A6AD6", "#D9506A", "#2A9DB8", "#B8932A", "#6C8A2E", "#C0619E", "#7D7F8C"]
GAIN = "#2E9E6A"
LOSS = "#D9475A"


def color(i: int) -> str:
    return PALETTE[i % len(PALETTE)]


def nice_ticks(lo: float, hi: float, count: int = 4) -> list[float]:
    """"Nice" steps (1, 2, 2.5, 5 × 10^n) covering [lo, hi] with about `count` ticks."""
    if not hi > lo:
        return [lo]
    raw = (hi - lo) / count
    mag = 10 ** math.floor(math.log10(raw))
    step = next(m * mag for m in (1, 2, 2.5, 5, 10) if m * mag >= raw)
    first = math.ceil(lo / step) * step
    out, v = [], first
    while v <= hi + step * 1e-9:
        out.append(v)
        v += step
    return out


def _font(size: float, bold: bool = False) -> QFont:
    f = QFont()
    f.setPointSizeF(size)
    f.setBold(bold)
    return f


class Donut(QWidget):
    """Slices of positive values; hovering or clicking one selects it (`selected` signal), the hole shows its share."""

    selected = Signal(object)  # index or None

    def __init__(self):
        super().__init__()
        self.values: list[float] = []
        self.labels: list[str] = []
        self.offset = 0
        self.current: int | None = None
        self.center_text: tuple[str, str] = ("", "")
        self.setMouseTracking(True)
        self.setMinimumSize(180, 180)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)
        self.setFixedHeight(220)

    def set_data(self, labels: list[str], values: list[float], offset: int = 0) -> None:
        self.labels, self.values, self.offset = labels, values, offset
        self.current = None
        self.update()

    def set_current(self, i: int | None) -> None:
        self.current = i
        self.update()

    def _geometry(self) -> tuple[QPointF, float]:
        r = min(self.width(), self.height()) / 2 - 6
        return QPointF(self.width() / 2, self.height() / 2), r

    def index_at(self, pos) -> int | None:
        c, r = self._geometry()
        d = math.hypot(pos.x() - c.x(), pos.y() - c.y())
        if d < r * 0.55 or d > r:
            return None
        a = math.degrees(math.atan2(pos.y() - c.y(), pos.x() - c.x())) + 90
        a = a + 360 if a < 0 else a
        total = sum(v for v in self.values if v > 0)
        acc = 0.0
        for i, v in enumerate(self.values):
            if v <= 0:
                continue
            acc += v / total * 360
            if a <= acc:
                return i
        return None

    def mouseMoveEvent(self, event):
        i = self.index_at(event.position())
        if i != self.current:
            self.current = i
            self.selected.emit(i)
            self.update()

    def leaveEvent(self, event):
        if self.current is not None:
            self.current = None
            self.selected.emit(None)
            self.update()

    def paintEvent(self, event):
        total = sum(v for v in self.values if v > 0)
        if total <= 0:
            return
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        c, outer = self._geometry()
        thick = outer * 0.30
        start = 90.0  # Qt angles: counter-clockwise from 3 o'clock; we go clockwise from the top
        for i, v in enumerate(self.values):
            if v <= 0:
                continue
            sweep = v / total * 360
            on = self.current is None or self.current == i
            col = QColor(color(i + self.offset))
            col.setAlphaF(1.0 if on else 0.3)
            grow = outer * 0.04 if self.current == i else 0
            r = outer - thick / 2 - outer * 0.04 + grow
            pen = QPen(col, thick + grow)
            pen.setCapStyle(Qt.PenCapStyle.FlatCap)
            p.setPen(pen)
            gap = 0.8 if len([x for x in self.values if x > 0]) > 1 else 0
            p.drawArc(QRectF(c.x() - r, c.y() - r, 2 * r, 2 * r), int((start - gap / 2) * 16), int(-(sweep - gap) * 16))
            start -= sweep
        s = theme.scheme()
        top, bottom = self.center_text
        p.setPen(QColor(s.on_surface_variant))
        p.setFont(_font(9))
        inner = QRectF(c.x() - outer * 0.5, c.y() - 26, outer, 22)
        p.drawText(inner, Qt.AlignmentFlag.AlignCenter, top)
        p.setPen(QColor(s.on_surface))
        p.setFont(_font(12, True))
        p.drawText(QRectF(c.x() - outer * 0.6, c.y() - 4, outer * 1.2, 26), Qt.AlignmentFlag.AlignCenter, bottom)
        p.end()


class LineChart(QWidget):
    """The projection: years (0 = today) placed proportionally, a line per asset, the total thicker and filled. Hovering
    picks the nearest year (`picked`)."""

    picked = Signal(int)

    def __init__(self):
        super().__init__()
        self.x: list[float] = []
        self.series: list[tuple[str, str, list[float], bool]] = []  # label, colour, points, emphasized
        self.pick: int | None = None
        self.hidden = False
        self.y_label = lambda v: f"{v:.0f}"
        self.setMouseTracking(True)
        self.setMinimumHeight(260)

    def set_data(self, x, series, pick: int | None) -> None:
        self.x, self.series, self.pick = x, series, pick
        self.update()

    def _frame(self):
        return 60.0, self.width() - 12.0, 10.0, self.height() - 26.0

    def mouseMoveEvent(self, event):
        if not self.x:
            return
        left, right, _, _ = self._frame()
        v = (event.position().x() - left) / max(1.0, right - left) * self.x[-1]
        i = min(range(len(self.x)), key=lambda k: abs(self.x[k] - v))
        if i != self.pick:
            self.pick = i
            self.picked.emit(i)
            self.update()

    def paintEvent(self, event):
        if not self.x or not self.series:
            return
        s = theme.scheme()
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        allv = [v for _, _, pts, _ in self.series for v in pts]
        lo, hi = min(0.0, min(allv)), max(allv)
        hi = max(hi, lo + 1)
        ticks = nice_ticks(lo, hi)
        y_lo, y_hi = min(lo, ticks[0]), max(hi, ticks[-1])
        left, right, top, bottom = self._frame()
        px = lambda v: left + v / self.x[-1] * (right - left)  # noqa: E731
        py = lambda v: bottom - (v - y_lo) / (y_hi - y_lo) * (bottom - top)  # noqa: E731
        grid = QColor(s.outline_variant)
        grid.setAlphaF(0.5)
        p.setFont(_font(8.5))
        for t in ticks:
            p.setPen(QPen(grid, 1))
            p.drawLine(QPointF(left, py(t)), QPointF(right, py(t)))
            if not self.hidden:
                p.setPen(QColor(s.on_surface_variant))
                p.drawText(QRectF(0, py(t) - 8, left - 6, 16), Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter, self.y_label(t))
        p.setPen(QColor(s.on_surface_variant))
        roomy = len(self.x) < 2 or px(self.x[1]) - px(self.x[0]) >= 28  # else only today, +5, +10 and +20
        for v in self.x:
            if roomy or v % 5 == 0:
                p.drawText(QRectF(px(v) - 20, bottom + 4, 40, 16), Qt.AlignmentFlag.AlignCenter,
                           "Auj." if v == 0 else f"+{v:.0f}")
        for label, col, pts, emph in sorted(self.series, key=lambda t: t[3]):
            path = QPainterPath(QPointF(px(self.x[0]), py(pts[0])))
            for i in range(1, len(pts)):
                path.lineTo(px(self.x[i]), py(pts[i]))
            if emph:
                fill = QPainterPath(path)
                fill.lineTo(px(self.x[-1]), bottom)
                fill.lineTo(px(self.x[0]), bottom)
                fill.closeSubpath()
                g = QLinearGradient(0, top, 0, bottom)
                c1, c2 = QColor(col), QColor(col)
                c1.setAlphaF(0.22)
                c2.setAlphaF(0.0)
                g.setColorAt(0, c1)
                g.setColorAt(1, c2)
                p.fillPath(fill, QBrush(g))
            pen = QPen(QColor(col), 3 if emph else 1.6)
            pen.setCapStyle(Qt.PenCapStyle.RoundCap)
            p.setPen(pen)
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.drawPath(path)
        if self.pick is not None and 0 <= self.pick < len(self.x):
            gx = px(self.x[self.pick])
            pen = QPen(QColor(s.on_surface_variant), 1, Qt.PenStyle.DashLine)
            p.setPen(pen)
            p.drawLine(QPointF(gx, top), QPointF(gx, bottom))
            for _, col, pts, emph in self.series:
                p.setPen(Qt.PenStyle.NoPen)
                p.setBrush(QColor(col))
                r = 5 if emph else 3.5
                p.drawEllipse(QPointF(gx, py(pts[self.pick])), r, r)
        p.end()


class HistoryChart(QWidget):
    """Evenly spaced trading slots; the window lo..hi is shown. Wheel zooms around the pointer, a drag pans, hovering
    picks a point (`picked`, None when the pointer leaves); `window_changed` reports the window."""

    picked = Signal(object)
    window_changed = Signal(int, int)

    def __init__(self):
        super().__init__()
        self.values: list[float] = []
        self.lo = self.hi = 0
        self.pick: int | None = None
        self.trend = GAIN
        self.hidden = False
        self.y_label = lambda v: f"{v:.0f}"
        self.x_label = lambda i: str(i)
        self._drag: tuple[float, int, int] | None = None
        self.setMouseTracking(True)
        self.setMinimumHeight(260)
        self.setCursor(Qt.CursorShape.CrossCursor)

    def set_data(self, values: list[float], lo: int, hi: int, trend: str) -> None:
        self.values, self.lo, self.hi, self.trend = values, lo, hi, trend
        self.update()

    def _right(self) -> float:
        return self.width() - (8 if self.hidden else 64)

    def _index(self, x: float) -> int:
        f = min(1.0, max(0.0, x / max(1.0, self._right())))
        return max(self.lo, min(self.hi, round(self.lo + f * (self.hi - self.lo))))

    def _set_window(self, a: float, b: float) -> None:
        n = len(self.values)
        span = max(min(4, n - 1), min(n - 1, b - a))
        a = max(0.0, min(n - 1 - span, a))
        lo, hi = round(a), round(a + span)
        if (lo, hi) != (self.lo, self.hi):
            self.lo, self.hi = lo, hi
            self.window_changed.emit(lo, hi)
            self.update()

    def wheelEvent(self, event):
        if len(self.values) < 3:
            return
        zoom = 0.85 if event.angleDelta().y() > 0 else 1 / 0.85
        anchor = self.lo + min(1.0, max(0.0, event.position().x() / max(1.0, self._right()))) * (self.hi - self.lo)
        span = (self.hi - self.lo) * zoom
        a = anchor - (anchor - self.lo) * zoom
        self._set_window(a, a + span)

    def mousePressEvent(self, event):
        self._drag = (event.position().x(), self.lo, self.hi)

    def mouseReleaseEvent(self, event):
        self._drag = None

    def mouseMoveEvent(self, event):
        if self._drag and event.buttons():
            x0, lo, hi = self._drag
            shift = -(event.position().x() - x0) / max(1.0, self._right()) * (hi - lo)
            self._set_window(lo + shift, hi + shift)
            return
        i = self._index(event.position().x())
        if i != self.pick:
            self.pick = i
            self.picked.emit(i)
            self.update()

    def leaveEvent(self, event):
        self.pick = None
        self.picked.emit(None)
        self.update()

    def paintEvent(self, event):
        n = len(self.values)
        if n < 2 or self.hi <= self.lo:
            return
        s = theme.scheme()
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        shown = self.values[self.lo:self.hi + 1]
        y_min, y_max = min(shown), max(shown)
        pad = max((y_max - y_min) * 0.08, max(abs(y_max) * 0.002, 1.0))
        y_min, y_max = y_min - pad, y_max + pad
        right, top, bottom = self._right(), 6.0, self.height() - 24.0
        px = lambda i: (i - self.lo) / (self.hi - self.lo) * right  # noqa: E731
        py = lambda v: bottom - (v - y_min) / (y_max - y_min) * (bottom - top)  # noqa: E731
        grid = QColor(s.outline_variant)
        grid.setAlphaF(0.5)
        p.setFont(_font(8.5))
        if not self.hidden:
            for t in nice_ticks(y_min, y_max, 4):
                p.setPen(QPen(grid, 1))
                p.drawLine(QPointF(0, py(t)), QPointF(right, py(t)))
                p.setPen(QColor(s.on_surface_variant))
                p.drawText(QRectF(right + 6, py(t) - 8, 60, 16), Qt.AlignmentFlag.AlignLeft | Qt.AlignmentFlag.AlignVCenter, self.y_label(t))
        p.setPen(QColor(s.on_surface_variant))
        for k in range(5):
            i = self.lo + round((self.hi - self.lo) * k / 4)
            x = min(max(px(i) - 45, 0), right - 90)
            p.drawText(QRectF(x, bottom + 4, 90, 16), Qt.AlignmentFlag.AlignCenter, self.x_label(i))
        path = QPainterPath(QPointF(px(self.lo), py(self.values[self.lo])))
        for i in range(self.lo + 1, self.hi + 1):
            path.lineTo(px(i), py(self.values[i]))
        fill = QPainterPath(path)
        fill.lineTo(px(self.hi), bottom)
        fill.lineTo(px(self.lo), bottom)
        fill.closeSubpath()
        g = QLinearGradient(0, top, 0, bottom)
        c1, c2 = QColor(self.trend), QColor(self.trend)
        c1.setAlphaF(0.3)
        c2.setAlphaF(0.0)
        g.setColorAt(0, c1)
        g.setColorAt(1, c2)
        p.fillPath(fill, QBrush(g))
        pen = QPen(QColor(self.trend), 2.2)
        pen.setCapStyle(Qt.PenCapStyle.RoundCap)
        p.setPen(pen)
        p.drawPath(path)
        if self.pick is not None and self.lo <= self.pick <= self.hi:
            gx = px(self.pick)
            p.setPen(QPen(QColor(s.on_surface_variant), 1, Qt.PenStyle.DashLine))
            p.drawLine(QPointF(gx, top), QPointF(gx, bottom))
            p.setPen(Qt.PenStyle.NoPen)
            p.setBrush(QColor(self.trend))
            p.drawEllipse(QPointF(gx, py(self.values[self.pick])), 5, 5)
            p.setBrush(QColor("white"))
            p.drawEllipse(QPointF(gx, py(self.values[self.pick])), 2, 2)
        p.end()


class Gauge(QWidget):
    """A 0–100 % bar with the 40 % threshold marked (Télétravail)."""

    def __init__(self):
        super().__init__()
        self.pct = 0.0
        self.color = GAIN
        self.setFixedHeight(16)

    def set_value(self, pct: float, col: str) -> None:
        self.pct, self.color = pct, col
        self.update()

    def paintEvent(self, event):
        s = theme.scheme()
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        h = self.height() - 4
        r = h / 2
        p.setPen(Qt.PenStyle.NoPen)
        p.setBrush(QColor(s.surface_high))
        p.drawRoundedRect(QRectF(0, 2, self.width(), h), r, r)
        w = max(h, min(1.0, self.pct / 100) * self.width()) if self.pct > 0 else 0
        p.setBrush(QColor(self.color))
        if w:
            p.drawRoundedRect(QRectF(0, 2, w, h), r, r)
        p.setPen(QPen(QColor(s.on_surface), 2))
        x = self.width() * 0.4
        p.drawLine(QPointF(x, 0), QPointF(x, self.height()))
        p.end()
