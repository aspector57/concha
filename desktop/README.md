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

## Menu-bar version (milestone 3)

    .venv/bin/python desktop/concha_menubar.py

Shows the Concha ear-and-microphone icon in the menu bar (red while listening). Its menu
turns auto-typing on/off, copies the last dictation, and quits. Keep the Terminal window
open (minimize it) until the packaged app exists (milestone 4).

Files: `concha_dictate.py` is the engine and a Terminal-only version;
`concha_menubar.py` is the menu-bar wrapper around the same engine.

## Double-clickable app (milestone 4, option A: launcher)

    bash desktop/build_launcher.sh

Builds `dist/Concha.app` with the Concha icon. Drag it to Applications or the Dock, and
add it in System Settings > General > Login Items to start at login. It runs the code in
this project folder (so do not move the folder). Messages go to ~/Library/Logs/Concha.log.
macOS will ask for Microphone, Input Monitoring and Accessibility for "Concha".
