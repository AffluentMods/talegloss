# TaleGloss handoff

`milestone-0` is the branch the server pulls. It holds the redesign, the 30 library books and the
fixes from the full review (app 1.6.0, server migration `0010`).

## What is in it

- **App:** the approved redesign on every screen: Today, Library, book page, reader, Learn,
  Talk, Notebook, word review, profile, sign-in and the language sheet.
- **Library:** 15 books in Mexican Spanish and in German (30 editions), with English for every
  sentence, stored word meanings, covers and a voice cast. Register, word counts and rules:
  `server/talegloss/library/README.md`, `STANDARDS.md`, `FORMAT.md`.
- **Audiobooks:** "a different voice for each character" now works for library books. The voices
  come from `cast` in each `book.json`.
- **Seeding:** `seed_books` adds missing books. `seed_books --update` also gives books already
  on a shelf the current text and keeps the reading place, bookmarks and, when the words did not
  change, the audio.
- **Level estimate:** Japanese, Chinese and Korean text no longer needs a tokenizer; those
  languages show no level because the estimate does not fit them.

## To put it live

Follow `docs/deploy.md`: database dump, pull, `docker compose up -d --build` (migrations run on
start), health check, `seed_books --update`. Then update the GPU worker, then the app. Server first:
the new app needs it, while the old app keeps working with the new server.

## Tests

Run on the final code:

- Server: 409 tests pass on SQLite, 410 on Postgres 16. Migrations go up, down and up again on
  Postgres with data in the tables, and `alembic check` is clean. Ruff is clean.
- Android: 192 unit tests and 13 on-device tests pass, lint has no errors, the release build works.
- Emulator, against a throwaway server with canned answers: first-time setup, every tab in light
  and dark, reading, narration, word taps, download, reading and reviewing with the network off,
  undo, a lesson, typed chat, a notebook draft surviving a force close, look-up, an invite, the
  device list, and stopping a book.

## Reading side of the app

- Finished work (places, words read, time listened, ratings, lessons) goes through `data/Outbox.kt`:
  kept in `files/outbox.json` until the server confirms it, sent by WorkManager when the app is closed.
- `data/OfflineStore.kt` holds everything readable offline and belongs to one account.
- The place only moves forward (`ui/reader/ReadingPlace.kt`) unless the reader chooses "read from here".
- `audio/Playback.kt` is what screens use; `audio/Player.kt` keeps the playlist, sleep timer and place.
- `offline/`, `reminder/` and `widget/` are the downloads, the daily reminder and the home-screen widget.
- `src/test/.../TestApp.kt` runs the real repositories and view models against a pretend server.

## Not tested

- Live model answers. `python -m talegloss.evals --live` runs 42 cases for about 5.45 dollars.
- A real audiobook made with character voices on the GPU.
- The spoken tutor with a real microphone, the reminder, the widget and the lock-screen player.
- A real phone, a tablet, TalkBack, and the backup job in `docs/deploy.md`.

## Open

- Word meanings are thinner in the B2 and C1 books (4 to 9 percent of words); other taps there use
  live lookup.
- An undone review whose first answer reached the server just as the connection dropped stays counted.
