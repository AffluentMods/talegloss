# TaleGloss handoff

State of the `redesign` branch (worktree `TaleGloss-redesign`).
It is built on `origin/milestone-0`. Nothing from it is pushed, deployed or seeded on the real
server.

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

1. Merge `redesign` into `milestone-0` and push. The shared checkout
   `TaleGloss` has uncommitted edits (`difficulty.py`,
   `generate.py`, `base.py`, `de_de.py`, `ReaderScreen.kt`, `HANDOFF.md`) and three local commits.
   The branch already covers all of them in newer form, so they can be dropped after a look.
2. Deploy the server as described in `docs/deploy.md`.
3. On the server: `docker compose exec app python -m talegloss.seed_books --owner OWNER --update`.
   The ten original books get their edited text, and the twenty new ones are added.
4. Install the new app build.

## Tests

Run on the final code:

- Server: 243 tests pass, ruff check is clean, all 30 editions validate, level gate flags none.
- Android: lint has no errors, 64 unit tests and 13 on-device screen tests pass, the release build works.
- Emulator, against a throwaway server: sign-in, both libraries, book page, reader, word taps,
  English under the text, dark mode, and the reading place after `--update`.

## Reading side of the app

- Finished work (places, words read, time listened, ratings, lessons) goes through `data/Outbox.kt`:
  kept in `files/outbox.json` until the server confirms it, sent by WorkManager when the app is closed.
- `data/OfflineStore.kt` holds everything readable offline and belongs to one account.
- The place only moves forward (`ui/reader/ReadingPlace.kt`) unless the reader chooses "read from here".
- `audio/Playback.kt` is what screens use; `audio/Player.kt` keeps the playlist, sleep timer and place.
- `offline/`, `reminder/` and `widget/` are the downloads, the daily reminder and the home-screen widget.
- `src/test/.../TestApp.kt` runs the real repositories and view models against a pretend server.

## Not tested

- Live model answers (tutor, story writing, explanations). `python -m talegloss.evals --live` runs
  38 cases for about 3.84 dollars.
- A real audiobook made with character voices on the GPU.
- Playback, the player sheet, downloads through WorkManager, the reminder and the widget on a device.
- A real phone, and the real server. `--update` was tried on SQLite only, not on Postgres.

## Open

- Word meanings are thinner in the B2 and C1 books (4 to 9 percent of words); other taps there use
  live lookup.
- `ruff format` would reformat `server/talegloss/gpu_worker/__main__.py`; left as it was.
