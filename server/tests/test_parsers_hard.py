"""Files as people really have them: odd encodings, sloppy EPUBs, huge pages, locked PDFs."""

import io
import time
import zipfile

import pytest
from PIL import Image

from talegloss.books import parsers
from talegloss.books.ingest import to_webp
from talegloss.books.parsers import ParseError, parse_epub, parse_pdf, parse_txt
from talegloss.books.segment import pieces, split_sentences
from tests.conftest import bearer
from tests.test_books import job_ctx, png_bytes, run_jobs  # noqa: F401  (fixture)

SENTENCE = "El zorro salta en la nieve y mira la casa. "


def epub(*pages, spine=None, extra=()):
    """Pages are (address in the manifest, file name in the zip or None, body)."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr(
            "META-INF/container.xml",
            '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
            '<rootfile full-path="content.opf"/></rootfiles></container>',
        )
        items = "".join(
            f'<item id="i{n}" href="{href}" media-type="application/xhtml+xml"/>'
            for n, (href, _, _) in enumerate(pages)
        )
        refs = "".join(
            f'<itemref idref="i{n}"/>' for n in (range(len(pages)) if spine is None else spine)
        )
        z.writestr(
            "content.opf",
            '<package xmlns="http://www.idpf.org/2007/opf">'
            '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>T</dc:title>'
            f"</metadata><manifest>{items}</manifest><spine>{refs}</spine></package>",
        )
        for _, name, body in pages:
            if name:
                z.writestr(name, f"<html><body>{body}</body></html>")
        for name, data in extra:
            z.writestr(name, data)
    return buf.getvalue()


def texts(book):
    return [[b.text for b in c.blocks if b.kind != "image"] for c in book.chapters]


@pytest.mark.parametrize("tail", ["", " "])  # an even and an odd number of bytes
def test_old_windows_text_is_not_read_as_utf16(tail):
    text = "El niño comió pan. La mañana está fría y él salió."
    assert texts(parse_txt((text + tail).encode("cp1252"), "x.txt")) == [[text]]


@pytest.mark.parametrize("encoding", ["utf-16", "utf-16-le", "utf-16-be", "utf-8-sig"])
def test_unicode_text_files(encoding):
    text = "El niño comió pan."
    assert texts(parse_txt(text.encode(encoding), "x.txt")) == [[text]]


def test_control_characters_never_reach_the_database():
    assert parsers.clean_text("El libro\x00") == "El libro"
    assert texts(parse_txt("Hola\x00 mundo.\n\nAdi\x01ós.".encode(), "x.txt")) == [
        ["Hola mundo.", "Adiós."]
    ]


def test_epub_addresses_are_decoded():
    book = parse_epub(
        epub(
            ("Cap%C3%ADtulo%201.xhtml", "Capítulo 1.xhtml", "<p>Uno.</p>"),
            ("a%20b.xhtml", "a%20b.xhtml", "<p>Dos.</p>"),  # named that way in the zip
        )
    )
    assert texts(book) == [["Uno."], ["Dos."]] and book.skipped == []


def test_epub_says_which_chapters_it_could_not_read():
    data = epub(("a.xhtml", "a.xhtml", "<p>Uno.</p>"), ("lost.xhtml", None, ""))
    book = parse_epub(data)
    assert texts(book) == [["Uno."]] and book.skipped == ["lost.xhtml"]


def test_skipped_chapters_reach_the_reader(client, owner, job_ctx):
    h = bearer(owner)
    data = epub(("a.xhtml", "a.xhtml", "<p>Uno.</p>"), ("lost.xhtml", None, ""))
    files = {"file": ("a.epub", data, "application/epub+zip")}
    book_id = client.post("/api/books/import", files=files, headers=h).json()["book"]["id"]
    run_jobs(job_ctx)
    detail = client.get(f"/api/books/{book_id}", headers=h).json()
    assert detail["status"] == "ready" and detail["skipped_chapters"] == ["lost.xhtml"]


def test_text_directly_in_a_div_is_kept():
    body = (
        "<h1>Uno</h1><div>En un <b>div</b>.<br/>Más.</div><div><p>Un párrafo.</p>Suelto.</div>"
        "<blockquote><p>Cita uno.</p><p>Cita dos.</p></blockquote>"
        "<script>no()</script><p>Con<i>sejo</i>.</p>"
    )
    book = parse_epub(epub(("a.xhtml", "a.xhtml", body)))
    assert book.chapters[0].title == "Uno"
    assert texts(book) == [
        ["En un div. Más.", "Un párrafo.", "Suelto.", "Cita uno.", "Cita dos.", "Consejo."]
    ]


def test_printed_readings_stay_out_of_the_words():
    body = "<p><ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>を読む。</p>"
    assert texts(parse_epub(epub(("a.xhtml", "a.xhtml", body)))) == [["漢字を読む。"]]


def test_a_page_listed_many_times_is_read_once():
    data = epub(("a.xhtml", "a.xhtml", "<p>Uno.</p>"), spine=[0] * 500)
    assert texts(parse_epub(data)) == [["Uno."]]


def test_one_picture_shown_often_is_stored_once(client, owner, job_ctx, settings):
    body = "<p>Uno.</p>" + '<p><img src="p.png"/></p>' * 30
    data = epub(("a.xhtml", "a.xhtml", body), extra=[("p.png", png_bytes())])
    files = {"file": ("a.epub", data, "application/epub+zip")}
    r = client.post("/api/books/import", files=files, headers=bearer(owner))
    run_jobs(job_ctx)
    folder = settings.storage_root / "books" / r.json()["book"]["id"] / "images"
    assert len(list(folder.iterdir())) == 1


def test_an_enormous_picture_is_left_out():
    buf = io.BytesIO()
    Image.new("1", (14000, 14000)).save(buf, "PNG")  # a few kilobytes, 200 million pixels
    assert to_webp(buf.getvalue()) is None
    buf = io.BytesIO()
    Image.new("RGB", (9000, 6000), (9, 9, 9)).save(buf, "JPEG")  # a big photo still works
    assert to_webp(buf.getvalue())[:4] == b"RIFF"


def test_one_endless_paragraph_is_split_and_read_quickly():
    started = time.monotonic()
    sentences = split_sentences(SENTENCE * 4000, "es-MX")
    assert len(sentences) == 4000 and set(sentences) == {SENTENCE.strip()}
    assert time.monotonic() - started < 20  # it took minutes
    book = parse_txt((SENTENCE * 3000).encode(), "x.txt")
    assert len(book.chapters) > 2
    assert all(c.words() <= parsers.MAX_CHAPTER_WORDS for c in book.chapters)
    assert sum(len(b.text.split()) for c in book.chapters for b in c.blocks) == 30000


def test_pieces_lose_nothing():
    spaced = "palabra " * 2000
    assert " ".join(pieces(spaced)) == spaced.strip()
    japanese = "昔々、村がありました。" * 1000
    assert "".join(pieces(japanese)) == japanese
    assert "".join(pieces("x" * 9001)) == "x" * 9001


def locked_pdf(password, algorithm):
    from pypdf import PdfWriter

    w = PdfWriter()
    w.add_blank_page(200, 200)
    w.encrypt(password, algorithm=algorithm)
    buf = io.BytesIO()
    w.write(buf)
    return buf.getvalue()


def test_a_locked_pdf_is_called_locked():
    with pytest.raises(ParseError, match="password"):
        parse_pdf(locked_pdf("secret", "RC4-128"))
    with pytest.raises(ParseError, match="damaged"):
        parse_pdf(b"%PDF-1.4 garbage")


def test_a_modern_encrypted_pdf_opens_with_an_empty_password():
    pytest.importorskip("cryptography")
    with pytest.raises(ParseError, match="scanned"):  # it opened: the page is just empty
        parse_pdf(locked_pdf("", "AES-256"))
    with pytest.raises(ParseError, match="password"):
        parse_pdf(locked_pdf("secret", "AES-256"))


def test_a_slow_pdf_is_given_up(monkeypatch):
    from pypdf import PdfWriter

    w = PdfWriter()
    w.add_blank_page(200, 200)
    buf = io.BytesIO()
    w.write(buf)
    monkeypatch.setattr(parsers, "PDF_SECONDS", -1)
    with pytest.raises(ParseError, match="too long"):
        parse_pdf(buf.getvalue())
