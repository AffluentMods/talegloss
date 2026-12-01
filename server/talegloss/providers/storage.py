"""File storage for book images, audio and imports.

Keys are relative, slash-separated paths such as "books/<id>/images/cover.webp".
The local implementation keeps them under one root directory and refuses any key
that would escape it.
"""

from pathlib import Path, PurePosixPath
from typing import Protocol


class InvalidStorageKey(ValueError):
    pass


class Storage(Protocol):
    def put(self, key: str, data: bytes) -> None: ...
    def get(self, key: str) -> bytes: ...
    def exists(self, key: str) -> bool: ...
    def delete(self, key: str) -> None: ...


class LocalStorage:
    def __init__(self, root: Path) -> None:
        self.root = root.resolve()

    def _path(self, key: str) -> Path:
        # Check the raw segments: PurePosixPath would silently normalise "a//b" and "./a".
        parts = key.split("/")
        if not key or "\\" in key or ":" in key or any(p in ("", ".", "..") for p in parts):
            raise InvalidStorageKey(key)
        path = (self.root / PurePosixPath(*parts)).resolve()
        if not path.is_relative_to(self.root):
            raise InvalidStorageKey(key)
        return path

    def put(self, key: str, data: bytes) -> None:
        path = self._path(key)
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_name(path.name + ".part")
        tmp.write_bytes(data)
        tmp.replace(path)

    def get(self, key: str) -> bytes:
        return self._path(key).read_bytes()

    def exists(self, key: str) -> bool:
        return self._path(key).is_file()

    def delete(self, key: str) -> None:
        self._path(key).unlink(missing_ok=True)

    def delete_prefix(self, prefix: str) -> None:
        """Removes a whole folder of keys, e.g. everything under books/<id>."""
        import shutil

        path = self._path(prefix.rstrip("/"))
        if path.is_dir():
            shutil.rmtree(path)

    def path(self, key: str) -> Path:
        """Filesystem path for serving a key directly."""
        return self._path(key)
