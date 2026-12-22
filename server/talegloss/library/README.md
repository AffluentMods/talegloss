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

All 15 books are finished in both languages: 30 editions, each written, then edited line by line
by a second editor who checked the prose, the English and the word meanings. Every edition has a
cover, a voice cast for the audiobook, and passes `validate_books` and `level_gate`.

| Book | Chapters | es-MX words | de-DE words |
|---|---|---|---|
| A1 key-thief | 4 | 1,714 | 1,705 |
| A1 noise-upstairs | 4 | 1,721 | 1,835 |
| A1 postcard-for-ana | 4 | 1,582 | 1,781 |
| A1 secondhand-robot | 4 | 1,562 | 1,802 |
| A1 shopping-list | 4 | 1,590 | 1,764 |
| A2 last-bus | 6 | 3,863 | 4,008 |
| A2 missing-cake | 6 | 3,857 | 4,152 |
| A2 wrong-number | 6 | 3,854 | 3,952 |
| A2 wrong-suitcase | 6 | 4,484 | 4,153 |
| B1 extra-minute | 8 | 7,694 | 8,318 |
| B1 last-episode | 8 | 8,270 | 8,249 |
| B1 mamas-kitchen | 8 | 7,711 | 8,479 |
| B2 echo-couriers-1 | 10 | 14,434 | 15,454 |
| B2 rope-team | 10 | 14,632 | 14,596 |
| C1 embers-of-calder-1 | 14 | 26,639 | 28,272 |

Two accepted notes from the level gate: the es-MX B1 books use some vocabulary nearer B2, and
chapter 4 of the de-DE C1 book reads as B2.

Word meanings are stored for the words a reader at that level is likely to tap: most words at A1
and A2, fewer from B1 up. A tapped word without a stored meaning is looked up live, which needs
a configured model on the server.

See [FORMAT.md](FORMAT.md) for the manifest and the seed command, including how to update books
that are already on a shelf.

## Changing a book

Read the prose on its own first for idiom, register and rhythm. Then compare it to the outline
and check every English sentence and gloss against the text. Run `validate_books` and
`level_gate` on the edition before committing.
