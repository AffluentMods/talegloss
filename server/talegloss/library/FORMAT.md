# Curated library

Put each edition in `<language>/<level>/<slug>/`, using a shared slug for both languages.
See the [shared register](README.md) for outlines and review status.

Each edition has a `book.json` manifest. Use the reviewed sentence count for each chapter.

```json
{
  "title": "Der Schlüssel",
  "chapters": [{"title": "Die Tür", "sentence_count": 1}]
}
```

Optional manifest fields are `author`, `description` and `cast`. The cast lists the characters
who speak, by the name the text uses, with a one-line voice description in English; the audiobook
gives each of them that voice. Without a cast the narrator reads everything.

```json
"cast": [{"name": "Mia", "voice": "A woman of 24, bright and quick, warm and playful."}]
```

A `cover.webp` (2:3) beside `book.json` becomes the book's cover. Chapter files start at
`01.json` and follow the manifest's order. Every chapter is a ChapterContent object.

```json
{
  "paragraphs": [{
    "id": "c0p0",
    "sentences": [{
      "id": "c0p0s0",
      "text": "Die Tür ist zu.",
      "translation": "The door is closed.",
      "words": [{"text": "Tür", "meaning": "door"}],
      "expressions": [{"text": "ist zu", "meaning": "is closed"}]
    }]
  }]
}
```

Chapter, paragraph and sentence IDs count from zero. Save as UTF-8 with NFC
diacritics. Every sentence needs English. Gloss text should match the form in the
sentence. Leave the word list empty to use live lookup; this needs a configured
model on the server. The script checks structure, counts and gloss matches.
Reviewers check for missing story beats, clipped prose, idiom and translation accuracy.

From `server/` with the backend environment active, validate and seed a selected edition.

```sh
python -m talegloss.validate_books --edition talegloss/library/de-DE/A1/the-key
python -m talegloss.seed_books --owner OWNER --edition talegloss/library/de-DE/A1/the-key
```

The directory above is an example. Omit `--edition` to load every edition under
the library root. For the Compose service, run the module with `docker compose exec app python -m`
once the files are in the image. The destination account must already exist.
Seeding adds missing books. Books already on the shelf keep their text and reading progress;
only the cover and cast are refreshed when they change.

To give books already on the shelf the current text as well, add `--update`:

```sh
python -m talegloss.seed_books --owner OWNER --update
```

The reading position and bookmarks move to the same sentence in the new text, or to the one
that replaced it. An audiobook stays when only paragraphs, quotation marks or glosses changed;
when any words changed it is removed and can be made again in the app. The update stops,
changing nothing, if one of the books is being narrated at that moment.
