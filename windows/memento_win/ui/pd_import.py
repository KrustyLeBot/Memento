"""The one-time import of PersonalDashboard's data, offered by Portfolio and Télétravail while neither file exists."""
from __future__ import annotations

from pathlib import Path

from PySide6.QtWidgets import QFileDialog, QMessageBox, QWidget

from ..core import pdimport


def ask_and_run(parent: QWidget, root: Path) -> bool:
    """Asks for PersonalDashboard's folder and imports it; True when something was written."""
    start = Path.home() / "Documents" / "PersonalDashboard"
    chosen = QFileDialog.getExistingDirectory(parent, "Dossier de PersonalDashboard",
                                              str(start if start.is_dir() else Path.home()))
    if not chosen:
        return False
    try:
        assets, overrides = pdimport.run_from_folder(root, Path(chosen))
    except (pdimport.ImportRefused, OSError) as error:
        QMessageBox.warning(parent, "Import PersonalDashboard", str(error))
        return False
    QMessageBox.information(parent, "Import PersonalDashboard",
                            f"Import terminé : {assets} actif{'s' if assets > 1 else ''} et "
                            f"{overrides} journée{'s' if overrides > 1 else ''} de télétravail modifiée"
                            f"{'s' if overrides > 1 else ''}.")
    return True
