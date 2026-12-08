# Mexican Spanish (`es-MX`) Library Style Sheet

This guide governs every `es-MX` book under `server/talegloss/library/es-MX/<level>/<slug>/`.
Every book is drafted natively in Mexican Spanish from the shared outline (never translated
word-for-word from English or German), then glossed in a second pass.

## 1. File Contract

Directory: `server/talegloss/library/es-MX/<level>/<slug>/`

- `book.json`:
  - `title`: Mexican Spanish book title
  - `author`: optional author pen name (no AI/model names)
  - `description`: optional short description in English or Mexican Spanish
  - `chapters`: ordered list of `{"title": "...", "sentence_count": N}`
- Chapter files: `01.json`, `02.json`, ... matching `ChapterContent` (`books/model.py`):
  - Root object: `{"paragraphs": [...]}`
  - Zero-based IDs: paragraph `c{chapter_idx}p{para_idx}`, sentence `c{chapter_idx}p{para_idx}s{sent_idx}` (e.g., `c0p0`, `c0p0s0` for chapter 1, paragraph 1, sentence 1).
  - `kind`: `"text"` for prose/dialogue; use `"heading"` only for section breaks inside a chapter (never duplicate the chapter title from `book.json`, which the reader already prints at the top).
  - Every `Sentence` has:
    - `id`: zero-based stable ID
    - `text`: UTF-8 Mexican Spanish sentence with proper diacritics (`á é í ó ú ü ñ`, `¿ ? ¡ !`)
    - `translation`: natural, reviewed English translation (never empty)
    - `words`: `[{"text": "...", "lemma": "...", "pos": "...", "meaning": "..."}]` (tier set after A1 pilot; every `text` must appear verbatim in `Sentence.text`)
    - `expressions`: `[{"text": "...", "meaning": "..."}]` for idioms, phrasal verbs, and Mexican slang (every `text` must appear verbatim in `Sentence.text`)

## 2. Mexican Spanish Voice & Punctuation

- **Vocabulary:** Natural contemporary Mexican Spanish by default (`carro`, `celular`, `platicar`, `ahorita`, `camión`, `computadora`, `chamba`, `qué padre`, `ni modo`, `no manches`, `órale`, `sale`, `¿mande?`, `¿qué onda?`). Avoid Peninsularisms (`coche`, `móvil`, `ordenador`, `vosotros`, `vale`, `tío`).
- **Pronouns:** `ustedes` for all plural you; never `vosotros`. Use `tú` among peers, friends, family, and young people; use `usted` with strangers of older age, authorities, or formal service interactions as natural in Mexico.
- **Dialogue punctuation (CRITICAL):** Because the validation script forbids em dashes and en dashes everywhere in the files, do **not** use Spanish dialogue raya (`—`). Use curly double quotation marks (`“...”`) for spoken dialogue (per `STANDARDS.md`), keeping `¿` and `¡` inside the quotes (`“¿Qué onda?”, dice Ana.`). Never use em dashes or en dashes in prose, translations, or glosses.
- **Slang & register:** Match `STANDARDS.md`. At A1, keep everyday neutral Mexican words (only `Michi` and `¡Qué rico!` as expressions). From A2 upward, gloss casual expressions like `¡Qué padre!` (casual) and context-dependent words like `ahorita` (right now / in a bit) in `expressions` on every use.

## 3. Level Targets (`es_mx.py` & `difficulty.py`)

Character and place names are passed to `difficulty.estimate()` so they are excluded from rarity counts.

| Level | Chapters | Total Words | Max Avg Words/Sent | Allowed Tenses & Grammar | Tone & Support |
|---|---:|---:|---:|---|---|
| **A1** | 4 | ~1,800 (~450/ch) | <= 8 | `presente` only (plus infinitives after `querer`/`poder`/`necesitar`) | Concrete everyday words, short punchy sentences, clear visual action, fun adventure |
| **A2** | 6 | ~4,500 (~750/ch) | <= 11 | `presente`, `pretérito`, `ir a + infinitivo`, `presente progresivo` | Everyday situations, lively dialogue, common past and near future |
| **B1** | 8 | ~9,000 (~1,125/ch) | <= 15 | `presente`, `pretérito`, `imperfecto`, `futuro`, `presente de subjuntivo` | Longer scenes, natural Mexican dialogue, everyday idioms |
| **B2** | 10 | ~16,000 (~1,600/ch) | <= 19 | All indicative, `subjuntivo presente e imperfecto`, `condicional` | Complex plot, rich idioms, regional flavor, series arc |
| **C1** | 12-15 | ~26k-33k (~2,200/ch) | <= 24 | All tenses and moods | Literary pacing, gripping progression fantasy / sci-fi / epic stakes, cultural depth |

## 4. Two-Pass Workflow

1. **Pass 1 (Prose):** Draft the chapter natively in Mexican Spanish following the outline beats, checking rhythm, dialogue naturalness, tense discipline, and average sentence length.
2. **Pass 2 (Glossing & Verification):**
   - Write natural, accurate English `translation` for every sentence (reflecting meaning and tone, not stiff calques).
   - Add `expressions` for every idiom, colloquial phrase, or Mexican expression (exact substring of `Sentence.text`).
   - Add `words` glosses at the agreed post-pilot tier (exact substring of `Sentence.text`, with `lemma`, `pos`, and contextual `meaning`).
   - Run Codex's validation script and confirm `difficulty.estimate()` passes the level gate before handing off to TaleGloss 1 for Spanish naturalness and translation review.
