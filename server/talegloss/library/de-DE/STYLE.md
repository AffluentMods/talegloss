# German editions: style sheet

How every `de-DE` book in this library is written and glossed. The writer follows it; the
reviewer checks against it.

## Language

- Standard German as written in Germany (Hochdeutsch), current spelling rules: ß after long
  vowels and diphthongs (Straße, weiß), ss after short vowels (muss, Fluss), nouns capitalised.
- Dialogue uses German quotation marks: „So?“, sagt sie. Inner quotes: ‚so‘.
- No em or en dashes anywhere. Where German would use a Gedankenstrich, use a comma, a colon,
  a full stop or an ellipsis (…).
- Written fresh from the shared outline, never translated from the Spanish edition or from
  English. Jokes, idioms and names change wherever German needs it.
- du between friends, family, children and young people; Sie with strangers, officials, older
  adults and at work. A change from Sie to du is a story beat, not an accident.
- Colloquial forms (gucken, kriegen, 'ne, gibt's) only in dialogue, and only from B1 up, unless
  the outline calls for a casual speaker. Regional words follow the setting the outline gives
  (Hamburg *Moin*, Berlin *Schrippe*) and are always glossed.

## Levels

The level rules (sentence length, narrative tense, grammar, slang, numbers) are in
`library/STANDARDS.md`, owned by TaleGloss 2. That file wins over anything here. In short for
German: A1 Präsens with *möchten, können, müssen*, separable verbs and *es gibt*, *weil* and
*dass* only sparingly; A2 adds Perfekt for past events; B1 narrates in Präteritum; numbers are
words at A1 and A2; modal particles (*doch, mal, ja, halt*) from A2 in dialogue.

## Files

The importer's contract (Codex, `TaleGloss-seed`):

```
library/de-DE/<level>/<slug>/
  book.json   {"title", "author" (optional), "description" (optional),
               "chapters": [{"title", "sentence_count"}, ...] in reading order}
  01.json     chapter 1, a ChapterContent object: {"paragraphs": [...]}
  02.json     chapter 2, and so on
```

## Chapter JSON

One file per chapter in the `ChapterContent` shape (`books/model.py`). Paragraph ids are
`c{chapter}p{paragraph}` and sentence ids `c{chapter}p{paragraph}s{sentence}`, all counting
from 0, so chapter 1 (`01.json`) starts at `c0p0s0`. `sentence_count` in book.json matches the
file.

- `translation`: natural English for the whole sentence, as an English reader would say it.
  Meaning first, not word order. Never empty.
- `expressions`: every idiom, fixed phrase, slang word and figure of speech, with its meaning in
  this sentence. `text` is copied exactly from the sentence, so it is found by search.
  - A separable verb split across the sentence ("Sie ruft ihre Mutter an.") cannot be one
    expression. Gloss the finite part as a word with the infinitive as its lemma
    (text "ruft", lemma "anrufen") and the particle as a word pointing to the same lemma.
- `words`: per the gloss tier set after the pilot. When used: `text` is the exact form in the
  sentence, `lemma` the dictionary form (nouns without article, verbs in the infinitive),
  `pos` one of noun (m/f/n), verb, adj, adv, pron, prep, conj, det, num, part, interj, and
  `meaning` the sense in this sentence.

## Before a chapter goes to review

1. Read aloud: every line of dialogue sounds like a German speaker of that age and place.
2. `difficulty.estimate()` with the book's names passed in is at or under the level.
3. Every sentence has a translation; every expression is found in its sentence.
4. No dashes, no English left in the German, no Spanish names or places unless the outline
   puts the story in a Spanish-speaking place.
