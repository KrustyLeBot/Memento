"""A whole-file JSON document edited from the pages (telework/telework.json, portfolio/portfolio.json): read with its
version, written only over the version the page read (409 otherwise, with the file as it is now reloaded by the
page). An unparsable file is reported and never overwritten."""
from __future__ import annotations

import json
import time
from pathlib import Path

from ..core import atomic
from ..errors import ApiError
from ..files import read_versioned, version_of

NONE = "none"  # the version of a missing file


def read(path: Path) -> tuple[dict | None, str]:
    """(parsed object or None when missing or empty, version). A parse failure is retried once (a sync may be
    replacing the file), then 422."""
    for attempt in (0, 1):
        found = read_versioned(path)
        if found is None or not found[0].strip():
            return None, found[1] if found else NONE
        try:
            data = json.loads(found[0].decode("utf-8"))
        except (ValueError, UnicodeDecodeError) as error:
            if attempt == 0:
                time.sleep(0.3)
                continue
            raise ApiError(422, f"{path.name} est illisible ({error}) : le fichier n'est pas modifié, corrigez-le ou "
                                "restaurez-le depuis la synchronisation.") from None
        if not isinstance(data, dict):
            raise ApiError(422, f"{path.name} est illisible : un objet JSON est attendu.")
        return data, found[1]
    raise AssertionError("unreachable")


def write(path: Path, expected: str, data: dict) -> str:
    """Writes `data` if the file is still at `expected`; returns the new version. Call under the data lock."""
    found = read_versioned(path)
    current = found[1] if found else NONE
    if expected != current:
        raise ApiError(409, "Modifié ailleurs entre-temps (synchronisation, autre appareil) : données rechargées, "
                            "refaites la modification.")
    body = (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    atomic.write_bytes(path, body)
    return version_of(body)
