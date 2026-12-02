# Artwork

The app has named slots for artwork. A slot with no picture simply doesn't show, so art can be
added a piece at a time. Generate the pictures (any image model), name each file after its slot,
and import them:

    python android/art/import_art.py <folder with the pictures>

The tool removes the flat background, erases a corner watermark, trims and resizes, and writes
`app/src/main/res/drawable-nodpi/art_<slot>.webp`. `logo` becomes the launcher icon.

## How to generate

- One character throughout. Make the character sheet first, then give that picture back to the
  model as the reference for every pose ("the same character, now ...").
- Plain single-colour background with nothing else in the frame: no ground, shadow, text or
  border. Bright green works unless the character is green; then use magenta.
- Square, 1024 px or larger, the whole character inside the frame with some margin.
- Same style for everything: flat vector cartoon, thick rounded shapes, bold dark outline, simple
  shading, big eyes.

## Slots

| File name | Where it shows |
|---|---|
| `logo` | The launcher icon: the character's face, centred |
| `mascot_wave` | Greeting on Today, the sign-in screen, ready to talk |
| `mascot_read` | Beside the next lesson on the path; empty library |
| `mascot_cheer` | Lesson passed, reviews finished |
| `mascot_think` | Tutor thinking; lesson not passed; nothing remembered yet |
| `mascot_sad` | Errors and "can't reach the server" |
| `mascot_listen` | Live talk, while it listens to you |
| `mascot_talk` | Live talk, while the tutor speaks |
| `mascot_write` | Empty notebook |
| `mascot_sleep` | Nothing to review; other empty places |
| `flame` | The streak, in the header |
| `star` | The daily goal |
| `tab_home`, `tab_library`, `tab_learn`, `tab_notebook`, `tab_translate` | The tab bar |
| `scene_free`, `scene_restaurant`, `scene_shopping`, `scene_travel`, `scene_work`, `scene_friends`, `scene_dating` | Tutor scenarios |
