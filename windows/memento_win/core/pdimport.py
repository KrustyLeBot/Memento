"""One-time import of PersonalDashboard's data (its portfolio.json and telework.json, same formats as ours) into the
Mémento folder. Offered only while neither file of Mémento exists, so it can never overwrite anything."""
from __future__ import annotations

import json
from pathlib import Path

from . import atomic
from .portfolio import PATH as PORTFOLIO_PATH, Portfolio
from .telework import PATH as TELEWORK_PATH, Telework

SOURCE_FILES = ("portfolio.json", "telework.json")


class ImportRefused(Exception):
    pass


def available(root: Path) -> bool:
    return not (Path(root) / PORTFOLIO_PATH).exists() and not (Path(root) / TELEWORK_PATH).exists()


def _parse(name: str, text: str | None) -> dict | None:
    if text is None or not text.strip():
        return None
    try:
        data = json.loads(text)
    except ValueError as error:
        raise ImportRefused(f"{name} est illisible : {error}") from None
    if not isinstance(data, dict):
        raise ImportRefused(f"{name} n'est pas un fichier de PersonalDashboard")
    return data


def run(root: Path, portfolio_text: str | None, telework_text: str | None) -> tuple[int, int]:
    """Writes both files (normalised through our own parser); returns (assets, telework overrides) imported."""
    if not available(root):
        raise ImportRefused("Des données Portfolio ou Télétravail existent déjà : import impossible")
    p_raw = _parse("portfolio.json", portfolio_text)
    t_raw = _parse("telework.json", telework_text)
    if p_raw is None and t_raw is None:
        raise ImportRefused("Ni portfolio.json ni telework.json trouvés")
    p = Portfolio.parse(p_raw)
    t = Telework.parse(t_raw)
    if p_raw is not None:
        atomic.write_text(Path(root) / PORTFOLIO_PATH, json.dumps(p.to_json(), ensure_ascii=False, indent=2) + "\n")
    if t_raw is not None:
        atomic.write_text(Path(root) / TELEWORK_PATH, json.dumps(t.to_json(), ensure_ascii=False, indent=2) + "\n")
    return len(p.assets), len(t.overrides)


def run_from_folder(root: Path, source: Path) -> tuple[int, int]:
    texts = []
    for name in SOURCE_FILES:
        f = Path(source) / name
        texts.append(f.read_text("utf-8") if f.is_file() else None)
    return run(root, *texts)
