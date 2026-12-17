"""Concha's personal settings: the word list, the speech language, launch at login.

Plain Python with no windows in it, so it is easy to read and to test.
The settings window (concha_settings_window.py) is the friendly face of this file.

Settings are saved as plain text in ~/Library/Application Support/Concha/settings.json.
(Your API key is NOT stored here; it stays in the .env settings file.)
"""

import json
import plistlib
from pathlib import Path

# What the language menu offers: (name shown, code Whisper understands).
# Telling Whisper the language up front skips its "which language is this?" guess,
# which is a little faster and stops it from ever answering in the wrong language.
LANGUAGES = [
    ("English", "en"),
    ("Spanish", "es"),
    ("French", "fr"),
    ("German", "de"),
    ("Italian", "it"),
    ("Portuguese", "pt"),
    ("Dutch", "nl"),
    ("Polish", "pl"),
    ("Auto-detect (a bit slower)", "auto"),
]

DEFAULTS = {"language": "en", "words": []}

MAX_WORDS = 200  # more than this would crowd the prompts we send
MAX_WORD_LENGTH = 60


def parse_words(text: str) -> list:
    """Turn what was typed in the word-list box into a clean list.

    One word or phrase per line (commas also separate them). Blank lines and
    repeats are dropped.
    """
    words, seen = [], set()
    for line in text.replace(",", "\n").splitlines():
        word = " ".join(line.split())[:MAX_WORD_LENGTH]
        if word and word.lower() not in seen:
            seen.add(word.lower())
            words.append(word)
    return words[:MAX_WORDS]


def load_settings(path: Path) -> dict:
    """Read the settings file; anything missing or unreadable falls back to defaults."""
    settings = dict(DEFAULTS)
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return settings
    if isinstance(data, dict):
        if data.get("language") in [code for _, code in LANGUAGES]:
            settings["language"] = data["language"]
        if isinstance(data.get("words"), list):
            settings["words"] = parse_words("\n".join(str(w) for w in data["words"]))
    return settings


def save_settings(path: Path, settings: dict) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(settings, indent=2, ensure_ascii=False), encoding="utf-8")


def whisper_language(settings: dict):
    """The language code to give Whisper, or None to let it detect."""
    code = settings.get("language", "en")
    return None if code == "auto" else code


def whisper_hint(words: list):
    """A short hint for Whisper so it spells your names the way you do (or None)."""
    if not words:
        return None
    hint = "Vocabulary: " + ", ".join(words) + "."
    return hint[:600]  # Whisper only has room for about 200 words of hint


# ------------------------------------------------------------ launch at login
# macOS starts anything described in a small "LaunchAgent" file when you log in.

LOGIN_FILE = Path.home() / "Library" / "LaunchAgents" / "com.concha.dictation.plist"


def login_item_enabled() -> bool:
    return LOGIN_FILE.exists()


def set_login_item(enabled: bool, app_path: str) -> None:
    """Turn "open Concha when I log in" on or off."""
    if not enabled:
        LOGIN_FILE.unlink(missing_ok=True)
        return
    LOGIN_FILE.parent.mkdir(parents=True, exist_ok=True)
    with open(LOGIN_FILE, "wb") as f:
        plistlib.dump(
            {
                "Label": "com.concha.dictation",
                "ProgramArguments": ["/usr/bin/open", "-a", app_path],
                "RunAtLoad": True,
            },
            f,
        )
