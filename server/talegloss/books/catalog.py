"""Project Gutenberg catalog: refresh from the official CSV feed, search locally, download EPUBs.

Gutenberg's own feed is used instead of a third-party API so the catalog keeps working when
that API is down. Project Gutenberg books are public domain in the United States; that is the
licence basis recorded on each added book.
"""

import csv
import io
import unicodedata

import httpx
from sqlalchemy import delete, func, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import CatalogEntry
from talegloss.languages import LANGUAGES as _ALL

CATALOG_URL = "https://www.gutenberg.org/cache/epub/feeds/pg_catalog.csv"
EPUB_URLS = (
    "https://www.gutenberg.org/ebooks/{id}.epub3.images",
    "https://www.gutenberg.org/ebooks/{id}.epub.images",
    "https://www.gutenberg.org/ebooks/{id}.epub.noimages",
)
BOOK_PAGE = "https://www.gutenberg.org/ebooks/{id}"
LICENSE = "Public domain in the USA (Project Gutenberg)"
USER_AGENT = "TaleGloss/0.1 (self-hosted language-learning reader)"
# Catalog entries keep the bare language ("es"); a book added from it takes the learner's variant.
LANGUAGES = {lang.catalog: lang.catalog for lang in _ALL.values() if lang.catalog}


class CatalogUnavailable(RuntimeError):
    pass


def fold(text: str) -> str:
    """Lower-case and strip accents, so 'quijote' finds 'Quijote' and 'arbol' finds 'árbol'."""
    norm = unicodedata.normalize("NFKD", text.lower())
    return "".join(c for c in norm if not unicodedata.combining(c))


def parse_catalog(csv_text: str) -> list[CatalogEntry]:
    rows = csv.DictReader(io.StringIO(csv_text))
    out: list[CatalogEntry] = []
    for r in rows:
        if (r.get("Type") or "Text").strip() != "Text":
            continue
        langs = [x.strip() for x in (r.get("Language") or "").split(";")]
        lang = next((LANGUAGES[x] for x in langs if x in LANGUAGES), None)
        if lang is None:
            continue
        num = (r.get("Text#") or "").strip()
        title = " ".join((r.get("Title") or "").split())
        if not num.isdigit() or not title:
            continue
        authors = " ".join((r.get("Authors") or "").split())
        out.append(
            CatalogEntry(
                id=f"gutenberg:{num}",
                source="gutenberg",
                source_id=num,
                title=title,
                authors=authors,
                language=lang,
                subjects=" ".join((r.get("Subjects") or "").split())[:2000],
                issued=(r.get("Issued") or "").strip()[:16],
                search_text=fold(f"{title} {authors}"),
            )
        )
    return out


async def refresh(session: AsyncSession, client: httpx.AsyncClient) -> int:
    try:
        resp = await client.get(
            CATALOG_URL, headers={"User-Agent": USER_AGENT}, timeout=120, follow_redirects=True
        )
    except httpx.HTTPError as e:
        raise CatalogUnavailable(f"Project Gutenberg is unreachable: {e}") from e
    if resp.status_code != 200 or "text/csv" not in resp.headers.get("content-type", "text/csv"):
        raise CatalogUnavailable(
            f"Project Gutenberg returned {resp.status_code}; it may be under maintenance."
        )
    entries = parse_catalog(resp.text)
    if not entries:
        raise CatalogUnavailable(
            "The Gutenberg catalog had no entries in any supported language; the format may have changed."
        )
    await session.execute(delete(CatalogEntry).where(CatalogEntry.source == "gutenberg"))
    session.add_all(entries)
    return len(entries)


async def search(
    session: AsyncSession, language: str | None, query: str, limit: int = 50, offset: int = 0
) -> tuple[list[CatalogEntry], int]:
    q = select(CatalogEntry)
    if language:
        base = language.split("-")[0]
        # Older catalogs stored a full code such as es-MX.
        q = q.where(or_(CatalogEntry.language == base, CatalogEntry.language.like(f"{base}-%")))
    for term in fold(query).split()[:6]:
        q = q.where(
            or_(CatalogEntry.search_text.contains(term), CatalogEntry.subjects.ilike(f"%{term}%"))
        )
    total = await session.scalar(select(func.count()).select_from(q.subquery()))
    rows = await session.scalars(q.order_by(CatalogEntry.title).offset(offset).limit(limit))
    return list(rows), total or 0


async def download_epub(client: httpx.AsyncClient, source_id: str) -> bytes:
    last = ""
    for url in EPUB_URLS:
        try:
            r = await client.get(
                url.format(id=source_id),
                headers={"User-Agent": USER_AGENT},
                timeout=120,
                follow_redirects=True,
            )
        except httpx.HTTPError as e:
            last = str(e)
            continue
        if r.status_code == 200 and r.content[:2] == b"PK":
            return r.content
        last = f"HTTP {r.status_code}"
    raise CatalogUnavailable(
        f"Could not download book {source_id} from Project Gutenberg ({last})."
    )
