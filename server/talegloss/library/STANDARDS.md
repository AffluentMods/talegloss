# Level standards for the library

These are the rules every edition is written and checked against. The numbers come from
`LevelGuide` in `talegloss/languages/es_mx.py` and `de_de.py`, which the level estimator
(`talegloss/books/difficulty.py`) also uses, so the writers, the gate and the app agree.

Owner: the level owner. Change a rule here, not in a chat, and say so in the review queue.

## 1. The numbers

| Level | Average sentence length (words) | Aim for | New words per 1,000 | Chapters | Words per chapter | Words per book |
|---|---|---|---|---|---|---|
| A1 | at most 8 | 5 to 8 | about 20 | 4 | 400 to 500 | about 1,800 |
| A2 | at most 11 | 7 to 11 | about 30 | 6 | 650 to 850 | about 4,500 |
| B1 | at most 15 | 10 to 15 | about 40 | 8 | 1,000 to 1,250 | about 9,000 |
| B2 | at most 19 | 12 to 19 | about 50 | 10 | 1,400 to 1,800 | about 16,000 |
| C1 | at most 24 | 14 to 24 | about 60 | 14 | 1,800 to 2,400 | about 29,000 |

- The maximum is the gate's hard line. The "aim for" band matters too: at B2 and C1, text that is
  much shorter than the band reads as childish, and the gate flags it.
- Vary sentence length. A C1 chapter averaging 18 words should still have five-word punches and
  forty-word sentences.
- "New words" means words a learner at the level below would not know. At A1 and A2, repeat every
  new word at least three times in the book.

## 2. Grammar by level

The narrative tense is fixed per level and language so every book at a level feels the same.

### Mexican Spanish (es-MX)

| Level | Narration | Allowed | Avoid |
|---|---|---|---|
| A1 | presente | presente, *ir a* + infinitivo only in dialogue, *hay*, *gustar*, *tener que* | any past tense, subjuntivo, condicional, object pronouns stacked (*se lo*) |
| A2 | pretérito for events, imperfecto for the scene around them (*era, estaba, llovía, mientras caminaba*), in short clauses | presente, pretérito, *ir a* + inf., presente progresivo, direct and indirect object pronouns | subjuntivo (except fixed *ojalá* in dialogue, glossed), condicional, pluscuamperfecto |
| B1 | pretérito and imperfecto, used for their real contrast | futuro, presente de subjuntivo (wishes, doubt, emotion, *para que*, *cuando* + future), perfecto, commands | imperfecto de subjuntivo except in *como si* and fixed phrases, long passives |
| B2 | free | all indicative, subjuntivo presente e imperfecto, condicional, *si* clauses of all types, pluscuamperfecto | nothing grammatical; keep idiom density readable |
| C1 | free, literary | everything, including futuro de probabilidad, varied register, literary inversion | nothing; avoid archaisms except as a deliberate effect |

### German (de-DE)

| Level | Narration | Allowed | Avoid |
|---|---|---|---|
| A1 | Präsens | Präsens, *möchten*, *können*, *müssen*, separable verbs, *es gibt* | past tenses, subordinate clauses except *weil* and *dass* sparingly, Genitiv |
| A2 | Präsens; past events in Perfekt; Präteritum only for *sein*, *haben* and the modal verbs | Perfekt, modal verbs, simple subordinate clauses (*weil, dass, wenn, als*), Dativ prepositions | Präteritum of full verbs in narration, Konjunktiv, Passiv |
| B1 | Präteritum (Perfekt in dialogue, as people speak) | Futur I, Konjunktiv II (*würde, hätte, wäre*, wishes and politeness), Relativsätze, Plusquamperfekt sparingly | Konjunktiv I, long nominal chains |
| B2 | Präteritum | all indicative, Konjunktiv I in reported speech, Konjunktiv II past, Passiv, Partizipialattribute in moderation | nothing grammatical; keep nominal style to narration, never in dialogue |
| C1 | Präteritum, literary | everything, including extended attributes, varied register, Konjunktiv I throughout reported speech | nothing; archaisms only as a deliberate effect |

## 3. Language rules

### Mexican Spanish

- **Mexico, not Spain:** *ustedes* (never *vosotros*), *carro/coche* (both fine), *celular*,
  *computadora*, *jugo*, *camión* (city bus), *departamento*, *platicar*, *manejar*, *rentar*,
  *lentes*, *chamarra*, *alberca*, *refresco*, *¿Mande?* for "pardon?".
- **Tú and usted** as Mexicans really use them: *usted* for elders, officials and strangers in
  service roles; *tú* among peers. Characters switching from *usted* to *tú* is a story beat; use it.
- **Diminutives** are natural and warm (*ahorita, cafecito, poquito, Michi*). Use them, and gloss
  any whose meaning shifts (*ahorita* can mean "later", not "now").
- **Slang by level** (always glossed in `expressions`):
  - A1: none, except the cat's name *Michi* and *¡Qué rico!*
  - A2: a few warm everyday ones: *¡Qué padre!*, *ahorita*, *¿Mande?*, *órale*.
  - B1: everyday colloquial: *chamba*, *lana*, *neta*, *¿Qué onda?*, *fresa*, *chido*, *no hay bronca*.
  - B2: full street register in dialogue: *güey*, *no manches*, *qué oso*, *chale*, *aguas*,
    *me late*, *está cañón*. Narration stays standard.
  - C1: whatever the character would say, including rough language when it is earned. Vulgar words
    get an `expressions` note saying how strong they are.
- **Dialogue punctuation:** curly double quotes “...” and no raya (the dash rule below forbids it).
  Start a new paragraph when the speaker changes.

### German

- **Standard German** (Hochdeutsch) in narration. Regional colour only in dialogue and only where
  the outline places the story: Hamburg (*Moin*, *Franzbrötchen*), Berlin (*Schrippe*, *icke*,
  *wa?*), Saxony, Swabia. Gloss every regional word.
- **du and Sie** as Germans use them: *Sie* with strangers, officials and older people; *du* among
  friends, family and young people. Switching from *Sie* to *du* is a story beat.
- **Modal particles** (*doch, mal, ja, halt, eben, schon, eigentlich*) are what makes German
  dialogue sound real. Use them from A2 in dialogue; gloss them as expressions when they change
  the tone of a sentence (*Komm doch mal her!*).
- **Spelling:** current official spelling, ß and umlauts always (never *ss* for *ß*, never *ae* for *ä*).
- **Dialogue punctuation:** „...“ (German low-high quotes). New paragraph when the speaker changes.

### Both

- **No em or en dashes anywhere** (— and –). The validator rejects them. Use a comma, a colon,
  parentheses or a new sentence. Hyphens in compound words are fine.
- **Numbers:** words at A1 and A2 (*tres*, *drei*); digits allowed from B1 for times, years and
  addresses.
- **Write for the language, not from English.** Jokes, idioms, food, insults, endearments and
  the rhythm of dialogue follow the language. If a beat in the outline doesn't land in your
  language, change how it happens and keep what it does for the story; note the change in the
  outline's language section.
- **Content:** adult readers. Violence, grief and romance are fine at every level when the
  outline calls for them; nothing sexually explicit; no real living people; real places and
  history treated respectfully.

## 4. Glossing

- **Every sentence** gets a natural English translation in `translation`: how an English
  speaker would say it, not word for word. Keep the tone (a joke stays a joke, slang becomes
  English slang of the same strength).
- **Every idiom, slang word, multi-word expression and culturally specific term** gets an entry
  in `expressions` with its meaning in context, and register when it matters ("casual", "rude",
  "regional: Hamburg").
- **Word glosses** (`words`) go on the words a reader at that level may not know. Write each one
  from its own sentence: *supo* is "found out" in one line and "tasted" in another. Never fill
  them in from a word list or a script; a missing gloss is looked up when the reader taps, a
  wrong one teaches a mistake.
- Glossed text must appear in its sentence exactly as written (the validator checks).

## 5. The level gate

Run by the level owner on every chapter once the validator passes.

```
cd server
uv run python -m talegloss.books.level_gate talegloss/library/es-MX/A1/key-thief
uv run python -m talegloss.books.level_gate --all          # every book
uv run python -m talegloss.books.level_gate --all --json   # for scripts
```

Chapter files follow FORMAT.md (`01.json`, `02.json` ..., ChapterContent); `book.json` is the
manifest and is skipped. Headings are not counted.

For each chapter and for the whole book the gate reports the level, the average sentence length,
the share of rare words and whether the sample is big enough to trust. It also prints
`difficulty.estimate()` unchanged as the "raw estimate", for comparison.

The gate's level leaves out two kinds of words before it counts rare ones:
- **names** from the outline's `names` block (hyphenated names are split: *Hamburg-Ottensen*);
- **taught words** (A1 and A2 only, where section 1 requires repetition): uncommon words the
  book uses three or more times. Section 1 asks writers to
  repeat new words; the raw estimate counts each repeat as another rare word, which pushed the
  German A1 pilot (*Oma* 17 times, *Schlüssel* 9) from A1 to B1. Taught words still count as words,
  just not as rare ones. From B1 up repeated words are not exempt: there the exemption could
  only lower the level, more so the longer the book.

A word counts as rare below a wordfreq Zipf score of **4.0 at A1 and A2** and **4.5 from B1
up** (the raw estimate's own value). At 4.5, inflected forms of basic verbs (*trinke*, *cocino*)
made textbook A1 German and Spanish read A2; at 4.0 a mid-band B2 chapter read B1. A name with a
German genitive *-s* (*Neles*) counts as the name.

A chapter is **flagged**, and goes back to its writer with the numbers and its rarest words, when:
- its average sentence length is over the level's maximum, or below the band at B2 and C1;
- the chapter has under 85% of the low end of the level's chapter length (section 1), or the
  book under 85% of its target: a short version of the story is a summary, not the book;
- the level is two or more above the target, or one above with sentences over the limit;
- the level is two or more below the target, or one below at B2 or C1.

A level one above the target with sentences in range is a **note** for the reviewer, not a flag:
on short chapters, word rarity is the noisier signal (inflected forms of basic verbs such as
*lacht* or *riecht* score as rare). Short chapters (under 150 words) say "too short to trust"
and are judged on the book total. The reviewer makes the final level call: the gate measures
sentence length and word rarity, not whether a learner at the level can follow the story.

## 6. Continuity

Each outline holds the book's bible: characters (name per edition, age, look, voice), places,
the timeline and the terms table. Rules:
- A fact stated in a chapter is canon for both editions. If a writer needs a new fact (a
  character's surname, a street), add it to the outline's continuity section before using it, so
  the other edition can match it or deliberately localize it.
- Invented terms (B2 and C1) use the terms table. A writer may pick a better word in their
  language; record it in the table and keep it consistent through the book and the series.
- B2 and C1 outline later books. Book 1 must not contradict them.
