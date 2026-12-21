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

Optional manifest fields are `author` and `description`. Chapter files start at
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
Seeding is insert-only. A repeat run skips existing editions for that owner and preserves
reading progress. Seed revised pilot content on a fresh test database or delete the
existing pilot book through the app before seeding again.