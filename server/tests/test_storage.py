import pytest

from talegloss.providers.storage import InvalidStorageKey, LocalStorage


def test_round_trip(tmp_path):
    s = LocalStorage(tmp_path)
    s.put("books/abc/images/cover.webp", b"data")
    assert s.exists("books/abc/images/cover.webp")
    assert s.get("books/abc/images/cover.webp") == b"data"
    s.delete("books/abc/images/cover.webp")
    assert not s.exists("books/abc/images/cover.webp")


@pytest.mark.parametrize(
    "key",
    ["", "../x", "a/../../x", "/etc/passwd", "a//b", "./a", "a\\..\\b", "C:/x", "a/./b"],
)
def test_rejects_keys_outside_root(tmp_path, key):
    s = LocalStorage(tmp_path / "root")
    with pytest.raises(InvalidStorageKey):
        s.put(key, b"x")


def test_no_partial_file_left_behind(tmp_path):
    s = LocalStorage(tmp_path)
    s.put("a/b.bin", b"1")
    assert sorted(p.name for p in (tmp_path / "a").iterdir()) == ["b.bin"]
