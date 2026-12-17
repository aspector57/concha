# Concha: visual redesign (Android)

Mockups made by the owner in Gemini (image generator) and used as the reference for rebuilding the
real Android screens in plain Kotlin. They are pictures, so the real app will differ slightly.
Sample words in them (Tomasz, Priya, kancha, the sizes 140 MB / 460 MB) are placeholders only.

## Status
| Screen | Mockup | Built in the app? |
|---|---|---|
| Main screen | `mockups/01-main-screen.jpg` (approved) | BUILT in 0.13.0 (shared look in `Ui.kt`; a "Add your Claude key" card shows only when no key is saved, until the key moves into Settings) |
| Settings, top half | `mockups/02-settings-top.webp` (approved) | BUILT in 0.13.1 |
| Settings, bottom half | `mockups/04-settings-bottom-FINAL.webp` (approved; `03-...OLD...` is the replaced arrow-text version) | BUILT in 0.13.1 (Claude key now lives in Settings) |
| Dictation log | `mockups/05-dictation-log.webp` (approved) | BUILT in 0.13.4 |
| Floating button states | not designed yet (idle faint grey, listening green, working orange; already built, just restyle) | no |
| Accuracy test | `mockups/06-accuracy-test.webp` (approved; real screen has Part 1 and Part 2 and an average per part) | BUILT in 0.13.5 |
| Cleanup check | `mockups/07-cleanup-check.webp` (approved; the case names and results in it are made-up examples) | BUILT in 0.13.5 |

The designs are finished and the owner said to start building (floating button stays as it is). Build order: shared look + main screen (done), Settings (incl. Claude key card), Dictation log, Accuracy test, Cleanup check.

## Decisions
- Dark theme (background about #14141A), rounded cards (about 24 px) with a thin border, outline icons,
  orange #E8571A pill for the main action, green #2E9E4F for on/listening, grey chips.
- Main screen: header with the Concha logo, a "Quick Dictation" card (Start talking + waveform),
  a collapsible "Last dictation" card (text, seconds, chips for model and email app), a Floating button
  toggle, and a 2x2 grid of tiles: Dictation log (count saved), Accuracy test, Cleanup check, Settings.
  Version number at the bottom.
- The Claude key moves into Settings (its own card under Speech model, masked, Show / Paste,
  "Key saved" chip, "Get a key" link). The main-screen "Claude key" link goes away; the tile says "Settings".
- Settings order: Speech model (2x2 tiles with size and Downloaded/Download state, selected one outlined orange),
  Claude key, Speech language, Microphone (segmented), Email mode (switch), Dictation log (switch, off by default),
  My words (chips with an x, "+ Add word"), Corrections (two-column list "When Concha hears" -> "Write", x to delete,
  "+ Add correction"; replaces typing an arrow), Teach Concha a word (Record, shows what Whisper heard, add to
  the corrections list), pinned orange Save button.
- Corrections are for names and special words only, not punctuation (a swap leaves a space before "!").
  The stored format stays the same ("heard -> write" lines) so existing corrections carry over.
- Never type a real key into an image tool; mockups use dots.

## The prompts used (paste into Gemini with the main-screen image attached)
Shared style line (put at the start of every prompt):

    Match the attached Concha main screen exactly in style: near-black background (#14141A), rounded cards
    (about 24 px) with a thin subtle border and slightly lighter fill, white titles, muted grey secondary
    text, outline-style icons, an orange (#E8571A) pill button for the main action, a green (#2E9E4F) toggle
    for "on", small grey rounded chips. Same fonts, same spacing, same top status bar and bottom gesture bar.
    Phone portrait, Samsung Galaxy S23 proportions. Crisp readable text, use the exact example text I give.
    One screen per image. No real brand logos or real people.

Screens still to design (one prompt each):
- Dictation log: back arrow + "Dictation log"; muted summary "12 saved, 3 flagged. Text only, only on this phone.";
  pill buttons Copy all, Copy flagged, Flagged only, Clear log; entry cards newest first, each with time and app
  ("Tue 14:32 | Gmail"), "Whisper heard" (grey), "Concha typed" (white), buttons "Flag as wrong" and "Add a note";
  three cards: normal, flagged (warm orange tint, orange FLAGGED chip, orange note "should have been Priya"), normal.
- Floating button states: small round Concha logo over a blurred messaging app with the keyboard open, three states
  side by side: idle (dark grey, about 40% see-through), listening (solid green, soft glow), working (solid orange);
  show the typed result in the text box.
- Accuracy test: back arrow, intro "Read each sentence out loud, then stop. Concha scores it.", "Part 1: Basics",
  sentence cards with Record and Play back; a finished card with chips "Whisper 89%", "Cleaned 93%", "1.4 s";
  pinned "Copy results".
- Cleanup check: summary card with "New 54/54" (green), "Old 50/54", "Email 4/4" (green); orange Run button;
  compact result rows with check marks; failed rows expand to Heard / Wanted / Got; pinned "Copy results".

The owner's logo files are in `assets/` (`logo.png`, `app_icon_1024.png`).

## Open follow-ups
- The owner has NOT yet tried the redesigned Dictation log (they were at work). Remind them to test it and give
  feedback if we do not get back to it within a few rounds. Turn it on in Settings > Dictation log, then Save.
- Floating button keeps its current look. All designed screens are now built (0.13.5); next is feedback and polish.
