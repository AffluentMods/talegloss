# The TaleGloss library

Original graded books, written natively in each language from one shared outline. Neither
edition is translated from the other or from English.

## Layout

```
library/
  README.md                 this file: the register of books
  STANDARDS.md              level standards, language rules, typography, the level gate
  outlines/
    <level>-<slug>.md       one outline per book, shared by every language edition
  es-MX/<level>/<slug>/     the Mexican Spanish edition: chapter JSON (ChapterContent)
  de-DE/<level>/<slug>/     the German edition
```

One outline serves every edition, so beats, characters and continuity live in one place. Each
outline has a section of setting notes per language (names, places, food, holidays, register)
and a `names` block per language that the level gate reads.

The `<slug>` is the same in every language folder. It is an English, language-neutral id, never
shown to readers. Titles shown to readers are in the outline, per language.

## Register

| Level | Slug | Spanish (es-MX) title | German (de-DE) title | Chapters | Words | Outline |
|---|---|---|---|---|---|---|
| A1 | `key-thief` | Michi y la llave | Moritz und der Schlüssel | 4 | about 1,800 | [outline](outlines/a1-key-thief.md) |
| A2 | `wrong-suitcase` | La maleta equivocada | Der falsche Koffer | 6 | about 4,500 | [outline](outlines/a2-wrong-suitcase.md) |
| B1 | `last-episode` | El último episodio | Die letzte Folge | 8 | about 9,000 | [outline](outlines/b1-last-episode.md) |
| B2 | `echo-couriers-1` | Los ecos de la ciudad (Mensajeros del eco, libro 1) | Das Echo der Stadt (Echokuriere, Band 1) | 10 | about 16,000 | [outline](outlines/b2-echo-couriers-1.md) |
| C1 | `embers-of-calder-1` | La Prueba de la Brasa (Las brasas de Calder, libro 1) | Die Glutprobe (Die Glut von Calder, Band 1) | 14 | about 29,000 | [outline](outlines/c1-embers-of-calder-1.md) |

Titles are working titles. Each writer may change their edition's title for a better one in
their language; record the change here and in the outline.

## Status

| Book | Outline | Writer confirmed es-MX | Writer confirmed de-DE | es-MX drafted | de-DE drafted | Gate | Reviewed |
|---|---|---|---|---|---|---|---|
| A1 key-thief | done | yes (Gemini) | yes (TaleGloss 1) | 4 of 4 | 4 of 4 | both A1, pass | es-MX by TaleGloss 1 |
| A2 wrong-suitcase | done | yes (Gemini) | yes (TaleGloss 1) | 6 of 6 (4,486 words) | 6 of 6 (4,143 words) | both A2, pass | |
| B1 last-episode | done | yes (Gemini) | yes (TaleGloss 1) | 8 of 8 (8,199 words) | 8 of 8 (8,162 words) | both pass (es-MX vocabulary nearer B2: reviewer note) | |
| B2 echo-couriers-1 | done | yes (Gemini) | yes (TaleGloss 1) | summary only (2,604 words) | 10 of 10 (15,416 words) | es-MX: flagged, too short; de-DE: passes | |
| C1 embers-of-calder-1 | done | yes (Gemini) | yes (TaleGloss 1) | summary only (3,063 words) | 14 of 14 (28,183 words) | es-MX: flagged, too short; de-DE: C1 (ch. 4 reads B2: reviewer call) | |
