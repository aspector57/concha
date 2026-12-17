# core/

Shared voice-cleanup logic. Today it is one script: `concha_clean.py`.

What it does: takes a recording, turns speech into text on your computer (Whisper),
asks Claude to remove "um"/"uh" and self-corrections without rewriting your voice,
then prints the raw text, the cleaned text, and how long it took.

Setup and commands: see the main instructions in the chat, or CLAUDE.md ("Running it").
