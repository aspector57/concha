# desktop/

The laptop app, Mac first.

**Milestones 1-2 (now):** `concha_dictate.py`. Hold the Fn (Globe) key, talk, let go. Concha
records, turns speech into text, cleans it, and types it where your cursor is. Your
clipboard is put back as it was. Needs the Accessibility permission for Terminal; without
it, the text is only copied to the clipboard. Turn typing off with `CONCHA_AUTOTYPE=0`.

Run it in Terminal (macOS asks for Microphone and Input Monitoring
permission for Terminal the first time):

    .venv/bin/python desktop/concha_dictate.py

Press Ctrl+C in that Terminal window to quit.

Want a different key? Set `CONCHA_HOTKEY` in `.env` (for example `alt_r` for Right Option).
