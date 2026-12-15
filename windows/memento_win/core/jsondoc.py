"""A JSON file of the synced folder that the app rewrites as a whole (portfolio/portfolio.json, telework/telework.json).

Rules shared with the phone: a missing file is empty data; a file that cannot be parsed is read again once (a sync
may be replacing it), then reported and never overwritten; a write is atomic and never replaces a version this
process has not read (another device changed it: the caller reloads instead)."""
from __future__ import annotations

import json
import time
from pathlib import Path

from . import atomic


class UnreadableFile(Exception):
    """The file exists but is not valid JSON: it is never overwritten."""


class ExternalChange(Exception):
    """The file changed on disk since it was read: the write was refused, the data must be read again."""


class JsonDoc:
    def __init__(self, path: Path, retry_delay: float = 0.3):
        self.path = Path(path)
        self.retry_delay = retry_delay
        self._seen: bytes | None = None
        self._read = False

    @property
    def exists(self) -> bool:
        return self.path.is_file()

    def _current(self) -> bytes | None:
        try:
            return self.path.read_bytes()
        except FileNotFoundError:
            return None

    def load(self) -> dict | None:
        """The parsed object, or None when the file is missing or empty."""
        for attempt in (0, 1):
            raw = self._current()
            if raw is None or not raw.strip():
                self._seen, self._read = raw, True
                return None
            try:
                data = json.loads(raw.decode("utf-8"))
            except (ValueError, UnicodeDecodeError) as error:
                if attempt == 1:
                    raise UnreadableFile(f"{self.path.name} est illisible : {error}") from None
                time.sleep(self.retry_delay)
                continue
            if not isinstance(data, dict):
                raise UnreadableFile(f"{self.path.name} est illisible : un objet JSON est attendu")
            self._seen, self._read = raw, True
            return data
        raise AssertionError("unreachable")

    def changed_on_disk(self) -> bool:
        return self._read and self._current() != self._seen

    def save(self, data: dict) -> None:
        if not self._read:
            raise ExternalChange(f"{self.path.name} n'a pas été lu avant d'être écrit")
        if self._current() != self._seen:
            raise ExternalChange(f"{self.path.name} a été modifié sur un autre appareil : données rechargées, "
                                 "refais ta modification.")
        body = (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        atomic.write_bytes(self.path, body)
        self._seen = body
