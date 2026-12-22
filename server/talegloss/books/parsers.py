"""Turns EPUB, TXT and PDF files into chapters of blocks (headings, paragraphs, images)."""

import io
import posixpath
import re
import zipfile
from dataclasses import dataclass, field
from pathlib import PurePosixPath

from bs4 import BeautifulSoup, Tag
from lxml import etree

MAX_CHAPTER_WORDS = 8000
MAX_FILE_BYTES = 80 * 1024 * 1024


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
        return sum(len(b.text.split()) for b in self.blocks if b.kind != "image")


@dataclass
class ParsedBook:
    title: str
    author: str = ""
    language: str | None = None
    description: str = ""
    chapters: list[ParsedChapter] = field(default_factory=list)
    cover: bytes | None = None
    cover_ext: str = ""


def _clean(text: str) -> str:
    return " ".join(text.replace("­", "").split())


def _split_long(chapters: list[ParsedChapter]) -> list[ParsedChapter]:
    """Keeps chapters to a size the reader loads comfortably."""
    out: list[ParsedChapter] = []
    for ch in chapters:
        if ch.words() <= MAX_CHAPTER_WORDS:
            out.append(ch)
            continue
        part, count, n = ParsedChapter(ch.title), 0, 1
        for b in ch.blocks:
            part.blocks.append(b)
            count += len(b.text.split())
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
    for enc in ("utf-8-sig", "utf-16"):
        try:
            text = data.decode(enc)
            if enc == "utf-16" and "\x00" in text:
                continue
            return text
        except UnicodeDecodeError:
            continue
    return data.decode("cp1252", errors="replace")


def parse_txt(data: bytes, filename: str = "") -> ParsedBook:
    text = strip_gutenberg(_decode(data)).replace("\r\n", "\n").replace("\r", "\n")
    if not text.strip():
        raise ParseError("The file is empty.")
    if "\n\n" in text.strip():
        raw = re.split(r"\n\s*\n", text)
        paragraphs = [_clean(p) for p in raw]
    else:
        paragraphs = [_clean(line) for line in text.split("\n")]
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
    title = PurePosixPath(filename).stem.replace("_", " ").strip() or "Untitled"
    return ParsedBook(title=title, chapters=_split_long(chapters))


# ---------- EPUB ----------

_NS = {
    "c": "urn:oasis:names:tc:opendocument:xmlns:container",
    "opf": "http://www.idpf.org/2007/opf",
    "dc": "http://purl.org/dc/elements/1.1/",
}
_BLOCKS = {"h1", "h2", "h3", "h4", "h5", "h6", "p", "li", "blockquote", "pre", "dd", "dt"}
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
    return _clean("".join(el.itertext())) if el is not None else ""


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
    except (KeyError, AttributeError) as e:
        raise ParseError("This EPUB is missing its table of contents (OPF).") from e
    base = posixpath.dirname(opf_path)

    def resolve(href: str, rel_to: str = base) -> str:
        return posixpath.normpath(posixpath.join(rel_to, href.split("#")[0]))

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
            cover, cover_ext = zf.read(path), _IMAGE_TYPES[mtype]

    spine = [
        manifest[r.get("idref")]
        for r in opf.iterfind("opf:spine/opf:itemref", _NS)
        if r.get("idref") in manifest
    ]
    chapters: list[ParsedChapter] = []
    for path, mtype, _ in spine:
        if path not in names or "html" not in mtype:
            continue
        soup = BeautifulSoup(zf.read(path), "lxml")
        body = soup.body or soup
        doc_dir = posixpath.dirname(path)
        current = ParsedChapter("")
        for el in body.descendants:
            if not isinstance(el, Tag):
                continue
            name = el.name.lower() if el.name else ""
            if name in ("img", "image"):
                src = el.get("src") or el.get("xlink:href") or el.get("href")
                if src:
                    ipath = resolve(src, doc_dir)
                    ext = PurePosixPath(ipath).suffix.lower().lstrip(".")
                    if ipath in names and ext in ("jpg", "jpeg", "png", "gif", "webp"):
                        img = zf.read(ipath)
                        if cover is None or img != cover:
                            current.blocks.append(
                                Block("image", image=img, image_ext="jpg" if ext == "jpeg" else ext)
                            )
                continue
            if name not in _BLOCKS or el.find_parent(list(_BLOCKS)) is not None:
                continue
            text = _clean(el.get_text(" "))
            if not text or _is_gutenberg_block(text):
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
    )


# ---------- PDF ----------


def parse_pdf(data: bytes, filename: str = "") -> ParsedBook:
    from pypdf import PdfReader
    from pypdf.errors import PdfReadError

    try:
        reader = PdfReader(io.BytesIO(data))
        if reader.is_encrypted:
            try:
                reader.decrypt("")
            except Exception as e:
                raise ParseError("This PDF is password-protected.") from e
        pages = [p.extract_text() or "" for p in reader.pages]
    except PdfReadError as e:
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
    meta = reader.metadata
    if meta is not None:
        if meta.title:
            book.title = _clean(str(meta.title)) or book.title
        if meta.author:
            book.author = _clean(str(meta.author))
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
