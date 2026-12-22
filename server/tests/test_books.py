import asyncio
import io
import uuid
import zipfile

import httpx
import pytest
from PIL import Image
from sqlalchemy.ext.asyncio import create_async_engine

from talegloss.books.catalog import parse_catalog
from talegloss.books.parsers import ParseError, parse_epub, parse_file, parse_txt
from talegloss.db.session import make_sessionmaker
from talegloss.jobs.handlers import JobContext
from talegloss.jobs.runner import run_one
from talegloss.providers.storage import LocalStorage
from tests.conftest import bearer


def png_bytes(color=(200, 50, 50)) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (40, 30), color).save(buf, "PNG")
    return buf.getvalue()


def make_epub(chapters=2, lang="es") -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("mimetype", "application/epub+zip")
        z.writestr(
            "META-INF/container.xml",
            '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
        )
        items = "".join(
            f'<item id="c{i}" href="text/ch{i}.xhtml" media-type="application/xhtml+xml"/>'
            for i in range(chapters)
        )
        spine = "".join(f'<itemref idref="c{i}"/>' for i in range(chapters))
        z.writestr(
            "OEBPS/content.opf",
            '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
            '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
            f"<dc:title>El zorro y la nieve</dc:title><dc:creator>Ana Ruiz</dc:creator><dc:language>{lang}</dc:language>"
            "</metadata><manifest>"
            '<item id="cover" href="img/cover.png" media-type="image/png" properties="cover-image"/>'
            '<item id="pic" href="img/fox.png" media-type="image/png"/>'
            f"{items}</manifest><spine>{spine}</spine></package>",
        )
        z.writestr("OEBPS/img/cover.png", png_bytes((10, 10, 10)))
        z.writestr("OEBPS/img/fox.png", png_bytes())
        for i in range(chapters):
            z.writestr(
                f"OEBPS/text/ch{i}.xhtml",
                f"<html><body><h1>Capítulo {i + 1}</h1>"
                "<p>El Sr. García vive en el bosque. El zorro salta en la nieve.</p>"
                '<p><img src="../img/fox.png"/></p>'
                "<p>¿Qué onda? —Nada, todo bien.</p>"
                "<p>This eBook is for the use of anyone anywhere... Project Gutenberg License www.gutenberg.org</p>"
                "</body></html>",
            )
    return buf.getvalue()


# ---------- parsers ----------


def test_parse_epub_structure_metadata_images():
    book = parse_epub(make_epub())
    assert book.title == "El zorro y la nieve"
    assert book.author == "Ana Ruiz"
    assert book.language == "es"
    assert book.cover is not None
    assert [c.title for c in book.chapters] == ["Capítulo 1", "Capítulo 2"]
    kinds = [b.kind for b in book.chapters[0].blocks]
    assert kinds == ["text", "image", "text"]  # Gutenberg licence paragraph dropped


def test_parse_txt_detects_chapters_and_strips_gutenberg():
    text = (
        "Header junk\n*** START OF THE PROJECT GUTENBERG EBOOK FOO ***\n\n"
        "CAPÍTULO I\n\nEra una noche oscura.\nLlovía.\n\nCAPÍTULO II\n\nAmaneció.\n\n"
        "*** END OF THE PROJECT GUTENBERG EBOOK FOO ***\nLicence text"
    )
    book = parse_txt(text.encode("utf-8"), "mi_libro.txt")
    assert book.title == "mi libro"
    assert [c.title for c in book.chapters] == ["CAPÍTULO I", "CAPÍTULO II"]
    assert book.chapters[0].blocks[0].text == "Era una noche oscura. Llovía."
    assert all("Licence" not in b.text for c in book.chapters for b in c.blocks)


def test_parse_txt_latin1_fallback():
    book = parse_txt("Él comió.\n\nAdiós.".encode("cp1252"), "x.txt")
    assert book.chapters[0].blocks[0].text == "Él comió."


def test_scanned_pdf_is_rejected_with_explanation():
    from pypdf import PdfWriter

    w = PdfWriter()
    w.add_blank_page(width=200, height=200)
    buf = io.BytesIO()
    w.write(buf)
    with pytest.raises(ParseError, match="scanned"):
        parse_file(buf.getvalue(), "scan.pdf")


def test_unsupported_and_damaged_files():
    with pytest.raises(ParseError):
        parse_file(b"PK\x03\x04garbage", "x.epub")
    with pytest.raises(ParseError):
        parse_file(b"data", "x.docx")


# ---------- import flow ----------


@pytest.fixture
def job_ctx(settings):
    engine = create_async_engine(settings.database_url)
    http = httpx.AsyncClient(transport=httpx.MockTransport(lambda r: httpx.Response(404)))
    ctx = JobContext(
        settings=settings,
        sessionmaker=make_sessionmaker(engine),
        storage=LocalStorage(settings.storage_root),
        http=http,
    )
    yield ctx
    asyncio.run(http.aclose())
    asyncio.run(engine.dispose())


def run_jobs(ctx, n=5):
    for _ in range(n):
        if asyncio.run(run_one(ctx)) is None:
            break


def test_import_epub_end_to_end(client, owner, job_ctx):
    h = bearer(owner)
    r = client.post(
        "/api/books/import",
        files={"file": ("zorro.epub", make_epub(), "application/epub+zip")},
        headers=h,
    )
    assert r.status_code == 202, r.text
    book_id, job_id = r.json()["book"]["id"], r.json()["job_id"]
    assert r.json()["book"]["status"] == "processing"

    run_jobs(job_ctx)

    job = client.get(f"/api/jobs/{job_id}", headers=h).json()
    assert job["status"] == "succeeded", job
    detail = client.get(f"/api/books/{book_id}", headers=h).json()
    assert detail["status"] == "ready"
    assert detail["title"] == "El zorro y la nieve"
    assert detail["language"] == "es-MX"
    assert detail["level"] in ("A1", "A2", "B1")
    assert detail["has_cover"] and detail["has_illustrations"]
    assert [c["title"] for c in detail["chapters"]] == ["Capítulo 1", "Capítulo 2"]

    ch = client.get(f"/api/books/{book_id}/chapters/0", headers=h).json()
    paras = ch["content"]["paragraphs"]
    assert ch["has_next"] is True
    assert [p["kind"] for p in paras] == ["text", "image", "text"]
    assert [s["text"] for s in paras[0]["sentences"]] == [
        "El Sr. García vive en el bosque.",
        "El zorro salta en la nieve.",
    ]
    assert paras[0]["sentences"][1]["id"] == "c0p0s1"

    img = client.get(
        f"/api/books/{book_id}/files/{paras[1]['image_key'].split('/', 2)[2]}", headers=h
    )
    assert img.status_code == 200 and img.content[:4] == b"RIFF"  # WebP
    assert client.get(f"/api/books/{book_id}/files/cover.webp", headers=h).status_code == 200
    assert client.get(f"/api/books/{book_id}/files/original.epub", headers=h).status_code == 404
    for bad in ("../../x", "%2e%2e/%2e%2e/x", "images/..%2f..%2f..%2fx"):
        assert client.get(f"/api/books/{book_id}/files/{bad}", headers=h).status_code in (404, 422)


def test_failed_import_reports_reason(client, owner, job_ctx):
    h = bearer(owner)
    r = client.post(
        "/api/books/import",
        files={"file": ("bad.epub", b"PK\x03\x04nope", "application/epub+zip")},
        headers=h,
    )
    run_jobs(job_ctx)
    book = client.get(f"/api/books/{r.json()['book']['id']}", headers=h).json()
    assert book["status"] == "failed"
    assert "damaged" in book["status_message"]
    assert client.get(f"/api/jobs/{r.json()['job_id']}", headers=h).json()["status"] == "failed"


def test_import_rejects_wrong_types(client, owner):
    h = bearer(owner)
    assert (
        client.post(
            "/api/books/import",
            files={"file": ("a.docx", b"x", "application/octet-stream")},
            headers=h,
        ).status_code
        == 415
    )
    assert (
        client.post(
            "/api/books/import", files={"file": ("a.txt", b"", "text/plain")}, headers=h
        ).status_code
        == 422
    )


def test_progress_bookmarks_and_delete(client, owner, job_ctx, settings):
    h = bearer(owner)
    r = client.post(
        "/api/books/import",
        files={"file": ("cuento.txt", "Hola.\n\nAdiós.".encode(), "text/plain")},
        headers=h,
    )
    book_id = r.json()["book"]["id"]
    run_jobs(job_ctx)

    p = client.put(
        f"/api/books/{book_id}/progress",
        json={"chapter_index": 0, "sentence_id": "c0p1s0", "percent": 0.5},
        headers=h,
    )
    assert p.status_code == 200
    books = client.get("/api/books", headers=h).json()
    assert books[0]["progress"]["sentence_id"] == "c0p1s0"

    m = client.post(
        f"/api/books/{book_id}/bookmarks",
        json={"chapter_index": 0, "sentence_id": "c0p0s0", "excerpt": "Hola."},
        headers=h,
    )
    assert m.status_code == 201
    assert len(client.get(f"/api/books/{book_id}", headers=h).json()["bookmarks"]) == 1
    assert (
        client.delete(f"/api/books/{book_id}/bookmarks/{m.json()['id']}", headers=h).status_code
        == 204
    )

    assert client.delete(f"/api/books/{book_id}", headers=h).status_code == 204
    assert client.get(f"/api/books/{book_id}", headers=h).status_code == 404
    assert not (settings.storage_root / "books" / book_id).exists()


# ---------- catalog ----------

CSV = (
    '"Text#","Type","Issued","Title","Language","Authors","Subjects","LoCC","Bookshelves"\n'
    '"2000","Text","2000-01-01","Don Quijote","es","Cervantes Saavedra, Miguel de","Fiction","",""\n'
    '"1","Text","1971-12-01","Declaration","en","Jefferson","","",""\n'
    '"5","Sound","2000-01-01","Audio","es","X","","",""\n'
    '"7","Text","2001-01-01","Märchen","de","Grimm, Jacob","Fairy tales","",""\n'
)


def test_parse_catalog_keeps_spanish_and_german_text_only():
    entries = parse_catalog(CSV)
    assert sorted(e.id for e in entries) == ["gutenberg:2000", "gutenberg:7"]
    assert {e.language for e in entries} == {"es", "de"}


def test_catalog_refresh_search_and_add(client, owner, settings):
    h = bearer(owner)

    def gutenberg(req: httpx.Request) -> httpx.Response:
        if req.url.path.endswith("pg_catalog.csv"):
            return httpx.Response(200, text=CSV, headers={"content-type": "text/csv"})
        if req.url.path == "/ebooks/2000.epub3.images":
            return httpx.Response(200, content=make_epub(1))
        return httpx.Response(404)

    engine = create_async_engine(settings.database_url)
    http = httpx.AsyncClient(transport=httpx.MockTransport(gutenberg))
    ctx = JobContext(
        settings=settings,
        sessionmaker=make_sessionmaker(engine),
        storage=LocalStorage(settings.storage_root),
        http=http,
    )
    try:
        assert client.post("/api/discover/refresh", headers=h).status_code == 202
        run_jobs(ctx)
        page = client.get("/api/discover?language=es-MX&q=quijote", headers=h).json()
        assert page["total"] == 1 and page["items"][0]["title"] == "Don Quijote"
        assert page["catalog_size"] == 2
        assert (
            client.get("/api/discover?q=marchen", headers=h).json()["items"][0]["language"]
            == "de-DE"
        )

        r = client.post("/api/discover/gutenberg:2000/add", headers=h)
        assert r.status_code == 202
        run_jobs(ctx)
        book = client.get(f"/api/books/{r.json()['book']['id']}", headers=h).json()
        assert book["status"] == "ready"
        assert book["kind"] == "catalog"
        assert "Public domain" in book["license"]
        assert (
            client.get("/api/discover?q=quijote", headers=h).json()["items"][0]["in_library"]
            is True
        )
    finally:
        asyncio.run(http.aclose())
        asyncio.run(engine.dispose())


def test_quick_translate_is_cached(ai_client, ai_owner, fake_claude):
    from talegloss.ai.schemas import QuickTranslation
    from tests.conftest import CANNED

    CANNED[QuickTranslation] = QuickTranslation(translation="The fox jumps.", note="")
    h = bearer(ai_owner)
    body = {"text": "El zorro salta.", "context": "En el bosque."}
    assert (
        ai_client.post("/api/translate/quick", json=body, headers=h).json()["translation"]
        == "The fox jumps."
    )
    ai_client.post("/api/translate/quick", json=body, headers=h)
    assert len(fake_claude.calls) == 1
    assert fake_claude.calls[0]["model"] == "claude-haiku-5-5"


@pytest.mark.parametrize(
    ("language", "text"),
    [
        (
            "ja-JP",
            "猫の話\n\n昔々、小さな村に一匹の猫が住んでいました。猫は毎朝、川を見ていました。",
        ),
        ("ko-KR", "고양이\n\n작은 마을에 고양이가 살았습니다. 고양이는 매일 강을 보았습니다."),
        ("zh-CN", "小猫\n\n从前，一个小村子里住着一只猫。猫每天早上看河。"),
    ],
)
def test_import_works_for_chinese_japanese_and_korean(client, owner, job_ctx, language, text):
    """wordfreq needs MeCab or jieba to tokenize these; the level estimate must not depend on them."""
    h = bearer(owner)
    r = client.post(
        "/api/books/import",
        files={"file": ("story.txt", text.encode(), "text/plain")},
        data={"language": language},
        headers=h,
    )
    assert r.status_code == 202, r.text
    run_jobs(job_ctx)
    book = client.get(f"/api/books/{r.json()['book']['id']}", headers=h).json()
    assert book["status"] == "ready", book.get("status_message")
    assert book["language"] == language
    assert book["level_detail"]["reliable"] is False
    assert book["level"] == ""  # no misleading label


def test_level_estimate_matches_wordfreq_for_spaced_languages():
    import wordfreq

    from talegloss.books.difficulty import zipf

    for word, base in [("cat", "en"), ("gato", "es"), ("Haus", "de"), ("кошка", "ru")]:
        assert zipf(word, base) == wordfreq.zipf_frequency(word, base)
    assert zipf("猫", "ja") > 3 and zipf("고양이", "ko") > 3 and zipf("猫", "zh") > 3


def test_unexpected_import_failure_shows_a_plain_message(client, owner, job_ctx, monkeypatch):
    """A bug or a missing package must not reach the app as a Python exception."""
    from talegloss.books import ingest

    def broken(*_a, **_k):
        raise ModuleNotFoundError("No module named 'MeCab'")

    monkeypatch.setattr(ingest, "estimate", broken)
    h = bearer(owner)
    r = client.post(
        "/api/books/import",
        files={"file": ("cuento.txt", "Hola.\n\nAdiós.".encode(), "text/plain")},
        headers=h,
    )
    run_jobs(job_ctx)

    async def retry_now():  # skip the backoff before the second (last) attempt
        from datetime import UTC, datetime

        from talegloss.db.models import Job

        async with job_ctx.sessionmaker() as session:
            job = await session.get(Job, uuid.UUID(r.json()["job_id"]))
            job.run_after = datetime.now(UTC)
            await session.commit()

    asyncio.run(retry_now())
    run_jobs(job_ctx)
    book = client.get(f"/api/books/{r.json()['book']['id']}", headers=h).json()
    assert book["status"] == "failed"
    assert "MeCab" not in book["status_message"] and "Error" not in book["status_message"]
    assert "server log" in book["status_message"]
    job = client.get(f"/api/jobs/{r.json()['job_id']}", headers=h).json()
    assert "server log" in job["error"] and "MeCab" not in job["error"]

    async def stored():
        from talegloss.db.models import Job

        async with job_ctx.sessionmaker() as session:
            return (await session.get(Job, uuid.UUID(r.json()["job_id"]))).error

    assert "MeCab" in asyncio.run(stored())  # the details stay with the job


def test_txt_chapters_are_found_in_every_language():
    from talegloss.books.parsers import parse_txt

    for first, second in (
        ("第一章", "第二章　海へ"),
        ("第1回", "第2回"),
        ("Глава первая", "Глава вторая"),
        ("Chapitre 1", "Chapitre 2"),
        ("Capítulo I", "Capítulo II"),
    ):
        text = f"{first}\n\nUno.\n\n{second}\n\nDos."
        titles = [c.title for c in parse_txt(text.encode(), "x.txt").chapters]
        assert len(titles) == 2 and titles[0] == first, titles
    # A sentence that merely starts like a heading stays text.
    assert len(parse_txt("第一章を読みました。\n\nはい。".encode(), "x.txt").chapters) == 1
