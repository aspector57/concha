"""Concha's personal settings: the word list, the speech language, launch at login.

Plain Python with no windows in it, so it is easy to read and to test.
The settings window (concha_settings_window.py) is the friendly face of this file.

Settings are saved as plain text in ~/Library/Application Support/Concha/settings.json.
(Your API key is NOT stored here; it stays in the .env settings file.)
"""

import json
import plistlib
import re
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

# How the settings window looks: (name shown, value).
APPEARANCES = [("Dark", "dark"), ("Light", "light"), ("Match my Mac", "system")]

# email_mode: format dictation as an email when the front app is an email app.
# tighten: shorten wordy or repeating dictation (off unless switched on).
# drop_period: in texting apps, remove the period at the very end of a message (it can read as
# cold in a text). period_off: the apps (by id, see TEXT_APPS) where the user turned that back off.
DEFAULTS = {"language": "en", "words": [], "corrections": [], "appearance": "dark",
            "email_mode": True, "tighten": False, "drop_period": True, "period_off": []}

# Mac email apps for email mode: the app's bundle id (its internal name) -> the name we show.
# Only the front app's name is ever used; nothing on screen is read. Webmail in a browser
# is not detected. A wrong or missing id here only means that app is not recognised.
EMAIL_APPS = {
    "com.apple.mail": "Apple Mail",
    "com.microsoft.Outlook": "Outlook",
    "org.mozilla.thunderbird": "Thunderbird",
    "com.mimestream.Mimestream": "Mimestream",
    "com.readdle.SparkDesktop": "Spark",
    "it.bloop.airmail2": "Airmail",
    "ch.protonmail.desktop": "Proton Mail",
}


# Web browsers, by bundle id. For these, email mode also looks at the front window's title to
# spot webmail (Gmail and so on). The title is only checked on this Mac; if it matches, just
# the site's name is used. The title itself is never sent anywhere.
BROWSERS = {
    "com.apple.Safari", "com.google.Chrome", "com.google.Chrome.canary",
    "org.mozilla.firefox", "com.microsoft.edgemac", "company.thebrowser.Browser",
    "com.brave.Browser", "com.operasoftware.Opera", "com.vivaldi.Vivaldi",
}

# A browser tab's title contains one of these (ignoring capitals) -> the webmail's name.
WEBMAIL_TITLES = [
    ("gmail", "Gmail"),
    ("outlook", "Outlook"),
    ("yahoo mail", "Yahoo Mail"),
    ("proton mail", "Proton Mail"),
    ("fastmail", "Fastmail"),
    ("icloud mail", "iCloud Mail"),
]


# Texting and chat apps for "drop the final period": (id, name shown, Mac app bundle ids,
# words to look for in a browser tab's title for the website version). Only the front app's
# name (and, for a browser, its tab title, matched here on the Mac) is used.
TEXT_APPS = [
    ("messages", "Messages", ["com.apple.MobileSMS"], []),
    ("whatsapp", "WhatsApp", ["net.whatsapp.WhatsApp"], ["whatsapp"]),
    ("slack", "Slack", ["com.tinyspeck.slackmacgap"], ["slack"]),
    ("discord", "Discord", ["com.hnc.Discord"], ["discord"]),
    ("telegram", "Telegram", ["ru.keepcoder.Telegram", "org.telegram.desktop"], ["telegram"]),
    ("signal", "Signal", ["org.whispersystems.signal-desktop"], []),
    ("gmessages", "Google Messages (website)", [], ["messages for web", "google messages"]),
]


def texting_app_id(bundle_id, window_title=None):
    """The id of the texting app you are in (an app, or a website in a browser), or None."""
    for app_id, _name, bundles, _needles in TEXT_APPS:
        if bundle_id in bundles:
            return app_id
    if bundle_id in BROWSERS and window_title:
        title = window_title.lower()
        for app_id, _name, _bundles, needles in TEXT_APPS:
            if any(needle in title for needle in needles):
                return app_id
    return None


def is_browser(bundle_id) -> bool:
    return bundle_id in BROWSERS


def webmail_name(window_title):
    """The webmail's name if a browser window's title looks like one, otherwise None."""
    title = (window_title or "").lower()
    for needle, name in WEBMAIL_TITLES:
        if needle in title:
            return name
    return None


def email_app_name(bundle_id):
    """The friendly name if `bundle_id` is an email app, otherwise None."""
    return EMAIL_APPS.get(bundle_id) if bundle_id else None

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


def parse_corrections(rows) -> list:
    """Clean up the corrections table: a list of {"heard": ..., "write": ...}.

    `rows` can be dicts like that, or [heard, write] pairs (what the window's table holds).
    Rows with an empty side, or where both sides are the same, are dropped.
    """
    fixes, seen = [], set()
    for row in rows or []:
        try:
            heard, write = (row["heard"], row["write"]) if isinstance(row, dict) else row
        except (TypeError, ValueError, KeyError):
            continue
        heard = " ".join(str(heard).split())[:MAX_WORD_LENGTH]
        write = " ".join(str(write).split())[:MAX_WORD_LENGTH]
        if heard and write and heard != write and heard.lower() not in seen:
            seen.add(heard.lower())
            fixes.append({"heard": heard, "write": write})
    return fixes[:MAX_WORDS]


def all_spellings(settings: dict) -> list:
    """Every spelling the user cares about: the word list plus the "write it as" side of
    their corrections. These go to Whisper (as a hint) and to the cleanup step."""
    spellings = list(settings.get("words", []))
    spellings += [fix["write"] for fix in settings.get("corrections", [])]
    seen, unique = set(), []
    for word in spellings:
        if word.lower() not in seen:
            seen.add(word.lower())
            unique.append(word)
    return unique


def apply_corrections(text: str, corrections) -> str:
    """Swap each "heard" spelling for the one the user wants. Whole words only (so "Zack"
    never changes inside "Zackary"), ignoring capital letters. Done in plain code, not by
    the AI, so it works the same way every time."""
    for fix in sorted(corrections or [], key=lambda f: -len(f["heard"])):
        pattern = r"(?<!\w)" + re.escape(fix["heard"]) + r"(?!\w)"
        text = re.sub(pattern, lambda _m, w=fix["write"]: w, text, flags=re.IGNORECASE)
    return text


def load_settings(path: Path) -> dict:
    """Read the settings file; anything missing or unreadable falls back to defaults."""
    settings = {k: (list(v) if isinstance(v, list) else v) for k, v in DEFAULTS.items()}
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return settings
    if isinstance(data, dict):
        if data.get("language") in [code for _, code in LANGUAGES]:
            settings["language"] = data["language"]
        if isinstance(data.get("words"), list):
            settings["words"] = parse_words("\n".join(str(w) for w in data["words"]))
        settings["corrections"] = parse_corrections(data.get("corrections"))
        if data.get("appearance") in [value for _, value in APPEARANCES]:
            settings["appearance"] = data["appearance"]
        for key in ("email_mode", "tighten", "drop_period"):
            if isinstance(data.get(key), bool):
                settings[key] = data[key]
        if isinstance(data.get("period_off"), list):
            known = {app_id for app_id, *_ in TEXT_APPS}
            settings["period_off"] = [a for a in data["period_off"] if a in known]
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
