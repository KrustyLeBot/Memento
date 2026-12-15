"""Dialogs of the Portfolio module: an asset (with its loan or its projection rate), a projection rate, and the
positions of a stock or crypto account."""
from __future__ import annotations

from datetime import date

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (QButtonGroup, QComboBox, QDialog, QFormLayout, QFrame, QGridLayout, QHBoxLayout, QLabel,
                               QLineEdit, QMessageBox, QPushButton, QToolButton, QVBoxLayout, QWidget)

from ..core import portfolio as pf
from . import finance_format as fmt
from . import icons, theme


def _number_field(value: float | None, placeholder: str = "") -> QLineEdit:
    field = QLineEdit("" if value is None else fmt.num(value, 6).replace(" ", ""))
    field.setPlaceholderText(placeholder)
    return field


def _buttons(dialog: QDialog, ok_label: str, on_ok, extra: QPushButton | None = None) -> QHBoxLayout:
    row = QHBoxLayout()
    if extra is not None:
        row.addWidget(extra)
    row.addStretch()
    cancel = QPushButton("Annuler")
    cancel.clicked.connect(dialog.reject)
    ok = QPushButton(ok_label)
    ok.setObjectName("primary")
    ok.setDefault(True)
    ok.clicked.connect(on_ok)
    row.addWidget(cancel)
    row.addWidget(ok)
    return row


class AssetDialog(QDialog):
    """Create or edit an asset. `outcome` is ("save", type, name, value, loan, rate) or ("delete",)."""

    def __init__(self, parent, p: pf.Portfolio, asset: pf.Asset | None):
        super().__init__(parent)
        self.asset = asset
        self.outcome: tuple | None = None
        self.setWindowTitle("Modifier l'actif" if asset else "Ajouter un actif")
        self.setMinimumWidth(480)
        layout = QVBoxLayout(self)
        layout.setSpacing(12)

        self.type = asset.type if asset else "livret"
        if asset is None:
            chips = QGridLayout()
            chips.setSpacing(6)
            group = QButtonGroup(self)
            for i, (key, label) in enumerate(pf.TYPES.items()):
                b = QPushButton(label)
                b.setObjectName("chip")
                b.setCheckable(True)
                b.setChecked(key == self.type)
                b.clicked.connect(lambda _=False, k=key: self._set_type(k))
                group.addButton(b)
                chips.addWidget(b, i // 4, i % 4)
            layout.addLayout(chips)
        else:
            kind = QLabel(pf.TYPES.get(asset.type, asset.type))
            kind.setStyleSheet(f"color: {theme.scheme().on_surface_variant};")
            layout.addWidget(kind)

        form = QFormLayout()
        self.name = QLineEdit(asset.name if asset else "")
        form.addRow("Nom", self.name)
        self.value = _number_field(asset.value if asset else None, "0")
        self.value_row = QLabel("Valeur (€)")
        form.addRow(self.value_row, self.value)
        loan = asset.loan if asset else None
        self.start = QLineEdit(loan.start_date if loan else date.today().isoformat())
        self.start.setPlaceholderText("AAAA-MM-JJ")
        self.months = QLineEdit(str(loan.duration_months) if loan else "")
        self.taeg = _number_field(loan.taeg if loan else None)
        self.borrowed = _number_field(loan.amount_borrowed if loan else None)
        self.loan_rows = [QLabel("Début"), QLabel("Durée (mois)"), QLabel("TAEG (%)"), QLabel("Montant emprunté (€)")]
        for label, field in zip(self.loan_rows, (self.start, self.months, self.taeg, self.borrowed)):
            form.addRow(label, field)
            field.textChanged.connect(self._preview)
        self.rate = _number_field(p.asset_rate(asset) if asset else None)
        self.rate.setPlaceholderText("Vide : 0 %/an")
        self.rate_row = QLabel("Rendement (%/an)")
        form.addRow(self.rate_row, self.rate)
        layout.addLayout(form)
        self.monthly = QLabel()
        self.monthly.setStyleSheet(f"color: {theme.scheme().on_surface_variant};")
        layout.addWidget(self.monthly)
        self.note = QLabel()
        self.note.setWordWrap(True)
        self.note.setStyleSheet(f"color: {theme.scheme().on_surface_variant}; font-size: 9pt;")
        layout.addWidget(self.note)

        delete = None
        if asset is not None:
            delete = QPushButton("Supprimer")
            delete.setStyleSheet(f"color: {theme.scheme().error};")
            delete.clicked.connect(self._delete)
        layout.addLayout(_buttons(self, "Enregistrer", self._save, delete))
        self._set_type(self.type)

    def _set_type(self, key: str) -> None:
        self.type = key
        debt, ticker = key == "dette", key in pf.TICKER_TYPES
        for w in (self.value, self.value_row):
            w.setVisible(not debt and not ticker)
        for w in (self.start, self.months, self.taeg, self.borrowed, *self.loan_rows, self.monthly):
            w.setVisible(debt)
        for w in (self.rate, self.rate_row):
            w.setVisible(key in pf.RATED_TYPES)
        self.note.setText("La valeur vient des positions (ticker × parts) au cours du jour." if ticker else
                          "Le rendement sert à la projection." if key in pf.RATED_TYPES else "")
        self.note.setVisible(bool(self.note.text()))
        self._preview()
        self.adjustSize()

    def _loan(self) -> pf.Loan | None:
        try:
            date.fromisoformat(self.start.text().strip())
        except ValueError:
            return None
        months, taeg, borrowed = fmt.parse(self.months.text()), fmt.parse(self.taeg.text()), fmt.parse(self.borrowed.text())
        if months is None or months <= 0 or months != int(months) or taeg is None or borrowed is None:
            return None
        return pf.Loan(self.start.text().strip(), int(months), taeg, borrowed)

    def _preview(self) -> None:
        loan = self._loan() if self.type == "dette" else None
        self.monthly.setText(f"Mensualité : {fmt.eur(loan.monthly, decimals=2)} · capital restant : "
                             f"{fmt.eur(loan.remaining(date.today()))}" if loan else "")

    def _save(self) -> None:
        name = self.name.text().strip()
        if not name:
            QMessageBox.warning(self, self.windowTitle(), "Le nom est obligatoire.")
            return
        value = 0.0
        if self.value.isVisible():
            parsed = fmt.parse(self.value.text())
            if parsed is None and self.value.text().strip():
                QMessageBox.warning(self, self.windowTitle(), "Valeur invalide.")
                return
            value = parsed or 0.0
        loan = None
        if self.type == "dette":
            loan = self._loan()
            if loan is None:
                QMessageBox.warning(self, self.windowTitle(),
                                    "Prêt incomplet : date de début (AAAA-MM-JJ), durée en mois, TAEG et montant.")
                return
        rate = None
        if self.type in pf.RATED_TYPES and self.rate.text().strip():
            rate = fmt.parse(self.rate.text())
            if rate is None:
                QMessageBox.warning(self, self.windowTitle(), "Rendement invalide.")
                return
        self.outcome = ("save", self.type, name, value, loan, rate)
        self.accept()

    def _delete(self) -> None:
        if QMessageBox.question(self, "Supprimer", f"Supprimer « {self.asset.name} » ?") == QMessageBox.StandardButton.Yes:
            self.outcome = ("delete",)
            self.accept()


class RateDialog(QDialog):
    """A projection rate typed by hand. For a stock category, empty goes back to the computed CAGR (`auto`)."""

    def __init__(self, parent, label: str, current: float | None, auto: float | None):
        super().__init__(parent)
        self.value: float | None = None
        self.setWindowTitle("Taux de projection")
        self.setMinimumWidth(380)
        layout = QVBoxLayout(self)
        title = QLabel(label)
        title.setStyleSheet("font-weight: 600;")
        layout.addWidget(title)
        self.field = _number_field(current)
        self.field.setPlaceholderText(f"Vide : CAGR auto ({fmt.rate(auto)})" if auto is not None else "Vide : 0 %/an")
        form = QFormLayout()
        form.addRow("Taux (%/an)", self.field)
        layout.addLayout(form)
        layout.addLayout(_buttons(self, "Enregistrer", self._save))

    def _save(self) -> None:
        text = self.field.text().strip()
        parsed = fmt.parse(text) if text else None
        if text and parsed is None:
            QMessageBox.warning(self, self.windowTitle(), "Taux invalide.")
            return
        self.value = parsed
        self.accept()


class HoldingsDialog(QDialog):
    """The positions of a stock or crypto account. Every change goes through `screen` (saved at once)."""

    def __init__(self, parent, screen, asset_id: int):
        super().__init__(parent)
        self.screen = screen
        self.asset_id = asset_id
        self.editing: int | None = None
        self.setMinimumWidth(560)
        layout = QVBoxLayout(self)
        layout.setSpacing(10)
        self.list = QVBoxLayout()
        self.list.setSpacing(2)
        layout.addLayout(self.list)

        self.form = QFrame()
        self.form.setObjectName("holdingForm")
        self.form.setStyleSheet(f"QFrame#holdingForm {{ background: {theme.scheme().surface_container}; "
                                "border-radius: 14px; }")
        f = QGridLayout(self.form)
        f.setContentsMargins(14, 12, 14, 12)
        self.form_title = QLabel()
        self.form_title.setStyleSheet("font-weight: 600;")
        f.addWidget(self.form_title, 0, 0, 1, 2)
        self.ticker = QLineEdit()
        self.ticker.setPlaceholderText("Ticker (CW8.PA)")
        self.ticker.textEdited.connect(lambda t: self.ticker.setText(t.upper()))
        self.shares = QLineEdit()
        self.shares.setPlaceholderText("Parts")
        f.addWidget(self.ticker, 1, 0)
        f.addWidget(self.shares, 1, 1)
        self.category = QComboBox()
        self.category.setEditable(True)
        self.category.lineEdit().setPlaceholderText("Catégorie (regroupe les graphiques), ex. MSCI World")
        f.addWidget(self.category, 2, 0, 1, 2)
        row = QHBoxLayout()
        row.addStretch()
        cancel = QPushButton("Annuler")
        cancel.clicked.connect(lambda: self._edit(None))
        self.ok = QPushButton()
        self.ok.setObjectName("primary")
        self.ok.clicked.connect(self._submit)
        row.addWidget(cancel)
        row.addWidget(self.ok)
        f.addLayout(row, 3, 0, 1, 2)
        layout.addWidget(self.form)

        bottom = QHBoxLayout()
        self.add = QPushButton("Ajouter une position")
        self.add.clicked.connect(lambda: self._edit(-1))
        bottom.addWidget(self.add)
        bottom.addStretch()
        close = QPushButton("Fermer")
        close.clicked.connect(self.accept)
        bottom.addWidget(close)
        layout.addLayout(bottom)
        self.rebuild()
        self._edit(-1 if not self._asset().holdings else None)

    def _asset(self) -> pf.Asset:
        return self.screen.data.asset(self.asset_id)

    def rebuild(self) -> None:
        try:
            a = self._asset()
        except (KeyError, AttributeError):
            self.reject()  # deleted or unreadable meanwhile
            return
        self.setWindowTitle(f"Positions · {a.name}")
        while self.list.count():
            item = self.list.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.setParent(None)
                widget.deleteLater()
        if not a.holdings:
            empty = QLabel("Aucune position pour ce compte.")
            empty.setStyleSheet(f"color: {theme.scheme().on_surface_variant};")
            self.list.addWidget(empty)
        hidden = self.screen.confidential
        quotes = self.screen.prices.quotes
        s = theme.scheme()
        for i, h in enumerate(a.holdings):
            line = QWidget()
            r = QHBoxLayout(line)
            r.setContentsMargins(4, 2, 0, 2)
            q = quotes.get(h.ticker)
            text = QLabel(f"<b>{h.ticker}</b><br><span style='color:{s.on_surface_variant}'>"
                          f"{fmt.shares(h.shares, hidden)} × {fmt.eur(q.price, hidden, 2) if q else '—'}"
                          f"{' · ' + self.screen.data.categories[h.ticker] if h.ticker in self.screen.data.categories else ''}"
                          "</span>")
            r.addWidget(text, 1)
            r.addWidget(QLabel(fmt.eur(q.price * h.shares, hidden) if q else "—"))
            edit = QToolButton()
            edit.setIcon(icons.icon("edit", s.on_surface, 18))
            edit.setToolTip("Modifier")
            edit.clicked.connect(lambda _=False, k=i: self._edit(k))
            delete = QToolButton()
            delete.setIcon(icons.icon("delete", s.on_surface, 18))
            delete.setToolTip("Supprimer")
            delete.clicked.connect(lambda _=False, k=i: self._delete(k))
            r.addWidget(edit)
            r.addWidget(delete)
            self.list.addWidget(line)
        known = sorted(set(self.screen.data.categories.values()), key=str.lower)
        current = self.category.currentText()
        self.category.clear()
        self.category.addItems([""] + known)
        self.category.setCurrentText(current)

    def _edit(self, index: int | None) -> None:
        self.editing = index
        self.form.setVisible(index is not None)
        self.add.setVisible(index is None)
        if index is None:
            return
        a = self._asset()
        h = a.holdings[index] if index >= 0 else None
        self.form_title.setText("Modifier la position" if h else "Nouvelle position")
        self.ok.setText("Enregistrer" if h else "Ajouter")
        self.ticker.setText(h.ticker if h else "")
        self.shares.setText(fmt.num(h.shares, 6).replace(" ", "") if h else "")
        self.category.setCurrentText(self.screen.data.categories.get(h.ticker, "") if h else "")
        self.ticker.setFocus()

    def _submit(self) -> None:
        ticker = pf.clean_ticker(self.ticker.text())
        shares = fmt.parse(self.shares.text())
        if not ticker or shares is None or shares < 0:
            QMessageBox.warning(self, self.windowTitle(), "Indique un ticker et un nombre de parts.")
            return
        index = None if self.editing is None or self.editing < 0 else self.editing
        if self.screen.set_holding(self.asset_id, index, ticker, shares, self.category.currentText()):
            self._edit(None)
            self.rebuild()

    def _delete(self, index: int) -> None:
        self.screen.delete_holding(self.asset_id, index)
        self._edit(None)
        self.rebuild()


def loan_line(asset: pf.Asset, monthly: float, hidden: bool) -> str:
    loan = asset.loan
    return f"{fmt.eur(monthly, hidden)}/mois · {loan.duration_months} mois · {fmt.num(loan.taeg, 2)} % TAEG"

