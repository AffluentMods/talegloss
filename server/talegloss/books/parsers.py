"""Turns EPUB, TXT and PDF files into chapters of blocks (headings, paragraphs, images)."""

import codecs
import io
import posixpath
import re
import time
import zipfile
import zlib
from collections.abc import Iterator
from dataclasses import dataclass, field
from pathlib import PurePosixPath
from urllib.parse import unquote

from bs4 import BeautifulSoup, CData, NavigableString, Tag
from lxml import etree

from talegloss.books.segment import pieces

MAX_CHAPTER_WORDS = 8000
MAX_FILE_BYTES = 80 * 1024 * 1024
MAX_PARAGRAPH = 6000  # characters; a longer one is split, or no chapter could be cut inside it
MAX_TEXT_BYTES = 40 * 1024 * 1024  # of XHTML in one EPUB
MAX_IMAGES = 2000
MAX_PDF_PAGES = 3000
PDF_SECONDS = 180


class ParseError(ValueError):
    """The file cannot be turned into a book. The message is shown to the user."""


@dataclass
class Block:
    kind: str  # text, heading, image
    text: str = ""
    image: bytes | None = None
    image_ext: str = ""


@dataclass
class ParsedChapter:
    title: str
    blocks: list[Block] = field(default_factory=list)

    def words(self) -> int:
        return sum(_size(b.text) for b in self.blocks if b.kind != "image")


@dataclass
class ParsedBook:
    title: str
    author: str = ""
    language: str | None = None
    description: str = ""
    chapters: list[ParsedChapter] = field(default_factory=list)
    cover: bytes | None = None
    cover_ext: str = ""
    skipped: list[str] = field(default_factory=list)  # parts that could not be read, by name


# Control characters that aren't spacing, and halves of a character pair. Postgres refuses NUL.
_JUNK = re.compile("[\x00-\x08\x0e-\x1b\x7f-\x84\x86-\x9f\xad\ud800-\udfff]")


def clean_text(text: str) -> str:
    return " ".join(_JUNK.sub("", text).split())


def _size(text: str) -> int:
    """Words, or an equivalent for scripts written without spaces."""
    return max(len(text.split()), len(text) // 8)


def _split_long(chapters: list[ParsedChapter]) -> list[ParsedChapter]:
    """Keeps chapters to a size the reader loads comfortably."""
    for ch in chapters:
        ch.blocks = [
            part
            for b in ch.blocks
            for part in (
                [Block(b.kind, t) for t in pieces(b.text, MAX_PARAGRAPH // 2)]
                if b.kind == "text" and len(b.text) > MAX_PARAGRAPH
                else [b]
            )
        ]
    out: list[ParsedChapter] = []
    for ch in chapters:
        if ch.words() <= MAX_CHAPTER_WORDS:
            out.append(ch)
            continue
        part, count, n = ParsedChapter(ch.title), 0, 1
        for b in ch.blocks:
            part.blocks.append(b)
            count += _size(b.text)
            if count >= MAX_CHAPTER_WORDS * 0.75 and b.kind == "text":
                out.append(part)
                n += 1
                part, count = ParsedChapter(f"{ch.title} ({n})" if ch.title else ""), 0
        if part.blocks:
            out.append(part)
    return [
        c
        for c in out
        if any(b.kind == "text" for b in c.blocks) or any(b.kind == "image" for b in c.blocks)
    ]


# ---------- Project Gutenberg boilerplate ----------

_PG_START = re.compile(r"\*\*\*\s*START OF (THE|THIS) PROJECT GUTENBERG.*?\*\*\*", re.I | re.S)
_PG_END = re.compile(r"\*\*\*\s*END OF (THE|THIS) PROJECT GUTENBERG", re.I)


def strip_gutenberg(text: str) -> str:
    m = _PG_START.search(text)
    if m:
        text = text[m.end() :]
    m = _PG_END.search(text)
    if m:
        text = text[: m.start()]
    return text


def _is_gutenberg_block(text: str) -> bool:
    t = text.lower()
    return "project gutenberg" in t and (
        "license" in t or "licence" in t or "ebook" in t or "www.gutenberg" in t
    )


# ---------- TXT ----------

_HEADING = re.compile(
    r"^(cap[ií]tulo|chapter|kapitel|parte|teil|libro|buch|book|part)\b[\s\w.:\-–—]*$|^[IVXLC]{1,7}\.?$"
    r"|^(chapitre|partie|capitolo|parte|cap[ií]tulo|глава|часть)\b[\s\w.:\-–—]*$"
    r"|^第\s*[0-9０-９〇一二三四五六七八九十百千]+\s*[章回話话節节編编部卷巻][^。！？]*$",
    re.I,
)


def _decode(data: bytes) -> str:
    if data.startswith((codecs.BOM_UTF16_LE, codecs.BOM_UTF16_BE)):
        return data.decode("utf-16", errors="replace")
    head = data[:2000]
    if head.count(0) > len(head) // 4:  # UTF-16 without its marker: every other byte is zero
        return data.decode("utf-16-be" if head[:1] == b"\0" else "utf-16-le", errors="replace")
    try:
        return data.decode("utf-8-sig")
    except UnicodeDecodeError:
        return data.decode("cp1252", errors="replace")


def parse_txt(data: bytes, filename: str = "") -> ParsedBook:
    text = strip_gutenberg(_decode(data)).replace("\r\n", "\n").replace("\r", "\n")
    if not text.strip():
        raise ParseError("The file is empty.")
    if "\n\n" in text.strip():
        raw = re.split(r"\n\s*\n", text)
        paragraphs = [clean_text(p) for p in raw]
    else:
        paragraphs = [clean_text(line) for line in text.split("\n")]
    paragraphs = [p for p in paragraphs if p]

    chapters: list[ParsedChapter] = [ParsedChapter("")]
    for p in paragraphs:
        if len(p) <= 80 and _HEADING.match(p):
            if chapters[-1].blocks:
                chapters.append(ParsedChapter(p))
            else:
                chapters[-1].title = p
            continue
        chapters[-1].blocks.append(Block("text", p))
    title = clean_text(PurePosixPath(filename).stem.replace("_", " ")) or "Untitled"
    return ParsedBook(title=title, chapters=_split_long(chapters))


# ---------- EPUB ----------

_NS = {
    "c": "urn:oasis:names:tc:opendocument:xmlns:container",
    "opf": "http://www.idpf.org/2007/opf",
    "dc": "http://purl.org/dc/elements/1.1/",
}
_BLOCKS = {"h1", "h2", "h3", "h4", "h5", "h6", "p", "li", "blockquote", "pre", "dd", "dt"}
_CONTAINERS = set(
    "div section article aside main header footer center figure figcaption table caption thead "
    "tbody tfoot tr td th ul ol dl hr nav form fieldset address".split()
)
# Readings printed over Japanese or Chinese characters would otherwise land inside the words.
_NOT_TEXT = ["rt", "rp", "script", "style", "head", "template"]
_IMAGE_TYPES = {
    "image/jpeg": "jpg",
    "image/png": "png",
    "image/gif": "gif",
    "image/webp": "webp",
    "image/svg+xml": "svg",
}


def _xml(data: bytes) -> etree._Element:
    return etree.fromstring(
        data, parser=etree.XMLParser(recover=True, resolve_entities=False, no_network=True)
    )


def _text_of(el: etree._Element | None) -> str:
    return clean_text("".join(el.itertext())) if el is not None else ""


def _blocks(node: Tag) -> Iterator[tuple[str, str]]:
    """The headings, paragraphs and images of a page in reading order, as (tag name, text or
    image address). Text directly inside a <div> counts as a paragraph."""
    loose: list[str] = []

    def flush() -> Iterator[tuple[str, str]]:
        text = clean_text("".join(loose))
        loose.clear()
        if text:
            yield "p", text

    for child in node.children:
        if isinstance(child, Tag):
            name = (child.name or "").lower()
            if name in ("img", "image"):
                yield from flush()
                if src := child.get("src") or child.get("xlink:href") or child.get("href"):
                    yield "img", str(src)
            elif name == "br":
                loose.append(" ")
            elif name in _BLOCKS or name in _CONTAINERS:
                yield from flush()
                if name in _BLOCKS and child.find([*_BLOCKS, *_CONTAINERS]) is None:
                    if text := clean_text(child.get_text(" " if child.find("br") else "")):
                        yield name, text
                    for img in child.find_all(["img", "image"]):
                        if src := img.get("src") or img.get("xlink:href") or img.get("href"):
                            yield "img", str(src)
                else:
                    yield from _blocks(child)
            elif child.find([*_BLOCKS, *_CONTAINERS, "img", "image"]) is not None:
                yield from flush()
                yield from _blocks(child)
            else:
                loose.append(child.get_text(" " if child.find("br") else ""))
        elif type(child) is NavigableString or isinstance(child, CData):
            loose.append(str(child))
    yield from flush()


def parse_epub(data: bytes) -> ParsedBook:
    try:
        zf = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile as e:
        raise ParseError("This EPUB is damaged (not a valid zip file).") from e
    names = set(zf.namelist())
    if sum(i.file_size for i in zf.infolist()) > MAX_FILE_BYTES * 4:
        raise ParseError("This EPUB is too large once unpacked.")

    try:
        container = _xml(zf.read("META-INF/container.xml"))
        opf_path = container.find(".//c:rootfile", _NS).get("full-path")
        opf = _xml(zf.read(opf_path))
    except (KeyError, AttributeError, TypeError, etree.XMLSyntaxError) as e:
        raise ParseError("This EPUB is missing its table of contents (OPF).") from e
    except (zipfile.BadZipFile, RuntimeError, NotImplementedError, zlib.error) as e:
        raise ParseError("This EPUB is damaged or locked.") from e
    base = posixpath.dirname(opf_path)

    def resolve(href: str, rel_to: str = base) -> str:
        """The file an address points at. Addresses are URL-encoded; file names in the zip aren't,
        except in some books that get it wrong."""
        path = posixpath.normpath(posixpath.join(rel_to, href.split("#")[0]))
        return path if path in names else unquote(path)

    def read(path: str) -> bytes | None:
        try:
            return zf.read(path)
        except (KeyError, zipfile.BadZipFile, RuntimeError, NotImplementedError, zlib.error):
            return None  # missing, damaged or locked

    meta = opf.find("opf:metadata", _NS)
    title = _text_of(meta.find("dc:title", _NS)) if meta is not None else ""
    author = _text_of(meta.find("dc:creator", _NS)) if meta is not None else ""
    language = _text_of(meta.find("dc:language", _NS)) if meta is not None else ""
    description = _text_of(meta.find("dc:description", _NS)) if meta is not None else ""
    description = (
        BeautifulSoup(description, "lxml").get_text(" ", strip=True) if description else ""
    )

    manifest = {}
    for item in opf.iterfind("opf:manifest/opf:item", _NS):
        manifest[item.get("id")] = (
            resolve(item.get("href", "")),
            item.get("media-type", ""),
            item.get("properties", ""),
        )

    cover, cover_ext = None, ""
    cover_id = next((i for i, (_, _, props) in manifest.items() if "cover-image" in props), None)
    if cover_id is None and meta is not None:
        m = meta.find("opf:meta[@name='cover']", _NS)
        cover_id = m.get("content") if m is not None else None
    if cover_id and cover_id in manifest and manifest[cover_id][0] in names:
        path, mtype, _ = manifest[cover_id]
        if mtype in _IMAGE_TYPES and mtype != "image/svg+xml":
            cover, cover_ext = read(path), _IMAGE_TYPES[mtype]

    skipped: list[str] = []
    spine: list[tuple[str, str, str]] = []
    for r in opf.iterfind("opf:spine/opf:itemref", _NS):
        item = manifest.get(r.get("idref"))
        if item is None:
            skipped.append(clean_text(r.get("idref") or "?"))
        elif item not in spine:  # a page listed twice is still one page
            spine.append(item)
    chapters: list[ParsedChapter] = []
    pictures: dict[str, bytes | None] = {}
    image_count = text_bytes = 0
    for path, mtype, props in spine:
        if "html" not in mtype or "nav" in props.split():
            continue
        page = read(path) if path in names else None
        if page is None:
            skipped.append(clean_text(PurePosixPath(path).name))
            continue
        text_bytes += len(page)
        if text_bytes > MAX_TEXT_BYTES:
            raise ParseError("This EPUB has more text than TaleGloss can take in one book.")
        soup = BeautifulSoup(page, "lxml")
        for tag in soup.find_all(_NOT_TEXT):
            tag.decompose()
        doc_dir = posixpath.dirname(path)
        current = ParsedChapter("")
        try:
            found = list(_blocks(soup.body or soup))
        except RecursionError:
            skipped.append(clean_text(PurePosixPath(path).name))
            continue
        for name, text in found:
            if name == "img":
                ipath = resolve(text, doc_dir)
                ext = PurePosixPath(ipath).suffix.lower().lstrip(".")
                if ipath not in names or ext not in ("jpg", "jpeg", "png", "gif", "webp"):
                    continue
                if ipath not in pictures:
                    pictures[ipath] = read(ipath)
                img = pictures[ipath]
                image_count += 1
                if img and img != cover and image_count <= MAX_IMAGES:
                    current.blocks.append(
                        Block("image", image=img, image_ext="jpg" if ext == "jpeg" else ext)
                    )
                continue
            if _is_gutenberg_block(text):
                continue
            if (
                name in ("h1", "h2")
                and current.blocks
                and any(b.kind == "text" for b in current.blocks)
            ):
                chapters.append(current)
                current = ParsedChapter(text)
                continue
            if name.startswith("h"):
                if not current.title and not any(b.kind == "text" for b in current.blocks):
                    current.title = text
                else:
                    current.blocks.append(Block("heading", text))
                continue
            current.blocks.append(Block("text", text))
        if current.blocks:
            chapters.append(current)

    chapters = _split_long(chapters)
    if not chapters:
        raise ParseError("No readable text found in this EPUB.")
    return ParsedBook(
        title=title or "Untitled",
        author=author,
        language=language or None,
        description=description[:2000],
        chapters=chapters,
        cover=cover,
        cover_ext=cover_ext,
        skipped=skipped[:200],
    )


# ---------- PDF ----------


PDF_LOCKED = "This PDF is password-protected. Save a copy without the password and add that."


def parse_pdf(data: bytes, filename: str = "") -> ParsedBook:
    from pypdf import PdfReader
    from pypdf.errors import DependencyError

    started = time.monotonic()
    pages: list[str] = []
    try:
        reader = PdfReader(io.BytesIO(data))
        # Many PDFs are encrypted with an empty password only to stop editing; those open.
        if reader.is_encrypted and not reader.decrypt(""):
            raise ParseError(PDF_LOCKED)
        if len(reader.pages) > MAX_PDF_PAGES:
            raise ParseError(f"PDFs up to {MAX_PDF_PAGES} pages are supported.")
        for page in reader.pages:
            if time.monotonic() - started > PDF_SECONDS:
                raise ParseError(
                    "This PDF takes too long to read. An EPUB or text version will work better."
                )
            pages.append(page.extract_text() or "")
        meta = reader.metadata
    except ParseError:
        raise
    except DependencyError as e:
        raise ParseError(PDF_LOCKED) from e
    except Exception as e:  # pypdf raises many kinds of error for a broken file
        raise ParseError("This PDF is damaged or not a PDF.") from e

    text = "\n".join(pages)
    if len(text.strip()) < 100 * max(1, min(len(pages), 3)):
        raise ParseError(
            "This PDF has no text layer (it looks scanned). Scanned PDFs are not supported yet; "
            "an EPUB or text version of the book will work."
        )

    text = re.sub(r"(\w)-\n(\w)", r"\1\2", text)  # rejoin hyphenated line breaks
    paragraphs: list[str] = []
    buf: list[str] = []
    for line in text.split("\n"):
        line = line.strip()
        if not line:
            if buf:
                paragraphs.append(" ".join(buf))
                buf = []
            continue
        if re.fullmatch(r"\d{1,4}", line):  # bare page numbers
            continue
        buf.append(line)
        if line.endswith((".", "!", "?", "»", "”", '"', ":")) and len(line) < 60:
            paragraphs.append(" ".join(buf))
            buf = []
    if buf:
        paragraphs.append(" ".join(buf))

    book = parse_txt("\n\n".join(paragraphs).encode("utf-8"), filename)
    if meta is not None:
        if meta.title:
            book.title = clean_text(str(meta.title)) or book.title
        if meta.author:
            book.author = clean_text(str(meta.author))
    return book


def parse_file(data: bytes, filename: str) -> ParsedBook:
    if len(data) > MAX_FILE_BYTES:
        raise ParseError("Files up to 80 MB are supported.")
    ext = PurePosixPath(filename.lower()).suffix
    if ext == ".epub" or data[:2] == b"PK":
        return parse_epub(data)
    if ext == ".pdf" or data[:5] == b"%PDF-":
        return parse_pdf(data, filename)
    if ext in (".txt", ".text", ".md", ""):
        return parse_txt(data, filename)
    raise ParseError("Supported formats are EPUB, PDF and TXT.")
