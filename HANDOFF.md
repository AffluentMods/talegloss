# TaleGloss handoff

`milestone-0` is the branch the server pulls. It holds the redesign, the 30 library books and the
fixes from the full review (app 1.6.1, server migration `0010`).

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

## Where it stands

The server runs this version (health checked on 2026-12-23). App 1.6.1 changes only the app, so the
server needs no update for it. The old 1.5.0 app was tested against the new server, and 1.6.x
installs over it keeping the sign-in and the reading place.

## To put it live

Follow `docs/deploy.md`: database dump, pull, `docker compose up -d --build` (migrations run on
start), health check, `seed_books --update`. Then update the GPU worker, then the app. Server first:
the new app needs it, while the old app keeps working with the new server.

## Tests

Run on the final code:

- Server: 409 tests pass on SQLite, 410 on Postgres 16. Migrations go up, down and up again on
  Postgres with data in the tables, and `alembic check` is clean. Ruff is clean.
- Android: 194 unit tests and 14 on-device tests pass, lint has no errors, the release build works.
- Emulator, against a throwaway server with canned answers: first-time setup, every tab in light
  and dark, reading, narration, word taps, download, reading and reviewing with the network off,
  undo, a lesson, typed chat, a notebook draft surviving a force close, look-up, an invite, the
  device list, and stopping a book.
- Also on the emulator: the player in the notification shade and on the lock screen, media buttons,
  the daily reminder (arrives with the app closed and books the next day's), the widget in light, dark
  and short sizes, tablet size both ways, a phone held sideways, and double text size. A scan of the
  main screens found no control without a label.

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
- The spoken tutor with a real microphone.
- A real phone or tablet, listening with TalkBack, and the backup job in `docs/deploy.md`.

## Open

- Word meanings are thinner in the B2 and C1 books (4 to 9 percent of words); other taps there use
  live lookup.
- An undone review whose first answer reached the server just as the connection dropped stays counted.
