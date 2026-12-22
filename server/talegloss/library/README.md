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
| A1 | `noise-upstairs` | El ruido de arriba | Der Lärm von oben | 4 | about 1,800 | [outline](outlines/a1-noise-upstairs.md) |
| A1 | `shopping-list` | La lista de mamá | Der Einkaufszettel | 4 | about 1,800 | [outline](outlines/a1-shopping-list.md) |
| A1 | `secondhand-robot` | El robot de segunda mano | Der Roboter vom Flohmarkt | 4 | about 1,800 | [outline](outlines/a1-secondhand-robot.md) |
| A1 | `postcard-for-ana` | Una postal para Ana | Eine Postkarte für Anna | 4 | about 1,800 | [outline](outlines/a1-postcard-for-ana.md) |
| A2 | `missing-cake` | ¿Quién se comió el pastel? | Wer hat die Torte gegessen? | 6 | about 4,500 | [outline](outlines/a2-missing-cake.md) |
| A2 | `wrong-number` | Número equivocado | Falsch verbunden | 6 | about 4,500 | [outline](outlines/a2-wrong-number.md) |
| A2 | `last-bus` | El último camión | Der letzte Bus | 6 | about 4,500 | [outline](outlines/a2-last-bus.md) |
| B1 | `extra-minute` | El minuto de más | Die geschenkte Minute | 8 | about 9,000 | [outline](outlines/b1-extra-minute.md) |
| B1 | `mamas-kitchen` | La fonda de mamá | Mamas Bude | 8 | about 9,000 | [outline](outlines/b1-mamas-kitchen.md) |
| B2 | `rope-team` | La cordada | Die Seilschaft | 10 | about 16,000 | [outline](outlines/b2-rope-team.md) |

Titles are working titles. Each writer may change their edition's title for a better one in
their language; record the change here and in the outline.

## Status

| Book | Outline | Writer confirmed es-MX | Writer confirmed de-DE | es-MX drafted | de-DE drafted | Gate | Reviewed |
|---|---|---|---|---|---|---|---|
| A1 key-thief | done | yes (Spanish writer) | yes (German writer) | 4 of 4 | 4 of 4 | both A1, pass | es-MX by the German writer |
| A2 wrong-suitcase | done | yes (Spanish writer) | yes (German writer) | 6 of 6 (4,486 words) | 6 of 6 (4,143 words) | both A2, pass | |
| B1 last-episode | done | yes (Spanish writer) | yes (German writer) | 8 of 8 (8,199 words) | 8 of 8 (8,162 words) | both pass (es-MX vocabulary nearer B2: reviewer note) | |
| B2 echo-couriers-1 | done | yes (Spanish writer) | yes (German writer) | 10 of 10 (14,015 words) | 10 of 10 (15,416 words) | both B2, pass | |
| C1 embers-of-calder-1 | done | yes (Spanish writer) | yes (German writer) | 14 of 14 (26,307 words) | 14 of 14 (28,183 words) | both C1, pass (de-DE ch. 4 reads B2: accepted) | |

See [FORMAT.md](FORMAT.md) for the manifest and seed command.

## Review queue

| Edition | Writer | Prose and translation | CEFR | Stage |
| --- | --- | --- | --- | --- |
| A1 de-DE pilot | German writer | Spanish writer | Level owner | Chapter 1 backend checks passed. Live Android pilot pending. |
| A1 es-MX | Spanish writer | German writer | Level owner | bc86377 validated and seeded with the full Spanish shelf. Editorial sign-off complete. |
| A1 de-DE | German writer | Spanish writer | Level owner | Four revised chapters at 668e120 validated and seeded. Editorial sign-off complete. |
| A2 es-MX | Spanish writer | German writer | Level owner | 9a4b620 validated and seeded with the full Spanish shelf. Editorial sign-off complete. |
| A2 de-DE | German writer | Spanish writer | Level owner | Six revised chapters validated and seeded. Editorial recheck passed. |
| B1 es-MX | Spanish writer | German writer | Level owner | cfff2f5 validated and seeded with the full Spanish shelf. Editorial sign-off complete. |
| B1 de-DE | German writer | Spanish writer | Level owner | Eight revised chapters at 4fc79c1 validated and seeded. Follow-up edits verified; full line review open. |
| B2 es-MX | Spanish writer | German writer | Level owner | cfb05a1 validated and seeded with the full Spanish shelf. Editorial sign-off complete. |
| B2 de-DE | German writer | Spanish writer | Level owner | Revised c7d8cb3 validated and seeded. Initial fixes verified; full line review open. |
| C1 es-MX | Spanish writer | German writer | Level owner | 44cffdd validated and seeded with the full Spanish shelf. Editorial and level sign-off complete. |
| C1 de-DE | German writer | Spanish writer | Level owner | Revised 9d1b55b validated and seeded. Focused edits verified; full line review open. |

Read the German prose on its own first for idiom, register and rhythm. Then compare
it to the outline and check every English sentence and gloss against the German.
Track revisions by edition, chapter and sentence ID and recheck changes before
sign-off. Advance in level when both editions pass validation, CEFR and language review.

Pilot gate covers the English toggle, stored translation on hold, model-backed
lookup after removing one word gloss, restoring that gloss and duplicate-free
reseeding. Use the result to set the word-gloss tier before full drafting.
