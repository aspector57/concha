# desktop/

The laptop app, Mac first.

**Milestone 1 (now):** `concha_dictate.py`. Hold the Fn (Globe) key, talk, let go. Concha
records, turns speech into text, cleans it, and copies the result to your clipboard.

Run it in Terminal (macOS asks for Microphone and Input Monitoring
permission for Terminal the first time):

    .venv/bin/python desktop/concha_dictate.py

Press Ctrl+C in that Terminal window to quit.

Want a different key? Set `CONCHA_HOTKEY` in `.env` (for example `alt_r` for Right Option).
