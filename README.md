# TaleGloss

**Read. Listen. Understand.**

An open-source Android app for learning languages through stories: illustrated graded readers,
AI-written short stories and novels, synchronized narration, tap-to-understand translation,
pronunciation practice and a Claude-powered tutor.

Ten languages, each with its own narrators, level guides and tutor guidance: Spanish (Mexico and
Spain), German, French, Italian, Portuguese (Brazil), Russian, Japanese, Korean and Mandarin
Chinese. Switch between the ones you're learning from the top of any screen; the app takes on
that language's colour.

TaleGloss is a personal project, built to be self-hosted; see [Status](#status).

## How it fits together

```
Android app ──► FastAPI backend (Docker Compose: API, worker, Postgres) ──► Claude API
                        ▲
                        │ claims image, narration and speech jobs
             GPU worker on a PC ──► ComfyUI, local text-to-speech, faster-whisper
```

- `android/`: Kotlin, Jetpack Compose, Hilt.
- `server/`: Python 3.12, FastAPI, SQLAlchemy, Alembic. Also holds the GPU worker and ComfyUI workflows.
- `deploy/`: Compose file and environment template for the server.
- `docs/`: setup and milestone notes.

## Status

All planned features are built; see [docs/milestones/2-8.md](docs/milestones/2-8.md) for what has
been verified with real models and devices.

- Translator and tutor (natural vs literal, slang and register, regional usage)
- Memory: the tutor remembers facts about you, words you're learning and mistakes you make,
  and corrections and new words become flashcards automatically (both can be turned off)
- A notebook for journal entries and notes, typed or handwritten with a stylus (converted to
  text on the phone), marked by the AI, sorted by topic and turned into study sheets
- Live spoken conversations with the tutor: hands-free turns, a reply spoken while it streams in,
  interruptible, with corrections shown on screen
- Reader for EPUB, PDF and TXT with tap-a-word and sentence translation; free Gutenberg classics
- AI-written short stories and novels with consistent characters, illustrated on your own GPU
- Narration with designed voices and synchronized sentence highlighting
- Spaced-repetition reviews, a structured course, streaks
- Pronunciation assessment with coaching

## Getting started

See [docs/setup.md](docs/setup.md).

## Fonts

The app bundles Geologica and Literata, both under the SIL Open Font License; the licences are in
`android/fonts-licenses/`.

## Models and licences

TaleGloss contains code only. It downloads no model weights and ships none. The image workflow
expects Qwen Image 2.1 in a local ComfyUI install. Each model you connect keeps its own licence,
and some text-to-speech models are licensed for non-commercial use only; check before using them
for anything else.

## Licence

Apache License 2.0. See [LICENSE](LICENSE).
