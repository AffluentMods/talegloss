import os
import subprocess
import sys

from tests.conftest import bearer


def test_starter_queues_books_at_the_learners_levels(client, owner, settings):
    h = bearer(owner)
    client.put("/api/me/languages/de-DE", json={"cefr_level": "A2"}, headers=h)
    env = {
        **os.environ,
        "TALEGLOSS_DATABASE_URL": settings.database_url,
        "TALEGLOSS_STORAGE_ROOT": str(settings.storage_root),
    }
    out = subprocess.run(
        [sys.executable, "-m", "talegloss.starter"],
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    assert out.returncode == 0, out.stderr
    assert "6 books queued" in out.stdout

    books = client.get("/api/books", headers=h).json()
    assert len(books) == 6
    assert all(b["kind"] == "original" and b["status"] == "processing" for b in books)
    levels = sorted((b["language"], b["level"]) for b in books)
    assert ("de-DE", "A2") in levels  # German follows the learner's German level
    assert ("es-MX", "A2") in levels  # the novella is one level up from A1


def test_starter_list_does_not_queue(client, owner, settings):
    env = {
        **os.environ,
        "TALEGLOSS_DATABASE_URL": settings.database_url,
        "TALEGLOSS_STORAGE_ROOT": str(settings.storage_root),
    }
    out = subprocess.run(
        [sys.executable, "-m", "talegloss.starter", "--list"],
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    assert out.returncode == 0, out.stderr
    assert client.get("/api/books", headers=bearer(owner)).json() == []


def test_starter_plans_generic_books_for_other_languages():
    from talegloss.starter import plan_for

    books = plan_for(["it-IT", "es-MX"])
    assert [b[0] for b in books].count("it-IT") == 2
    assert all("Italy" in b[5] for b in books if b[0] == "it-IT")
    assert [b[0] for b in books].count("es-MX") == 4
