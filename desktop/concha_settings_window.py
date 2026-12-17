"""The Concha settings window (Mac).

    .venv/bin/python desktop/concha_settings_window.py     # to look at it on its own

Opened from the menu-bar icon: "Settings...". It has your word list, the speech
language, and "open Concha when I log in".
"""

import sys

import objc
from AppKit import (
    NSApplication,
    NSBackingStoreBuffered,
    NSBezelStyleRounded,
    NSButton,
    NSColor,
    NSFont,
    NSMenu,
    NSMenuItem,
    NSObject,
    NSPopUpButton,
    NSScrollView,
    NSTextField,
    NSTextView,
    NSWindow,
    NSWindowStyleMaskClosable,
    NSWindowStyleMaskTitled,
)
from Foundation import NSMakeRect

import concha_settings as cs

SWITCH_BUTTON = 3  # NSButtonTypeSwitch: a checkbox
WIDTH, HEIGHT = 460, 440
_open_controller = None  # the one settings window that is open, if any


def _label(text, x, y, w, h, wrap=False, small=False, bold=False):
    field = (NSTextField.wrappingLabelWithString_ if wrap else NSTextField.labelWithString_)(text)
    field.setFrame_(NSMakeRect(x, y, w, h))
    if small:
        field.setFont_(NSFont.systemFontOfSize_(11))
        field.setTextColor_(NSColor.secondaryLabelColor())
    if bold:
        field.setFont_(NSFont.boldSystemFontOfSize_(13))
    return field


def ensure_edit_menu() -> None:
    """A menu-bar-only app has no Edit menu, so Cmd+C / Cmd+V would not work in the
    text box. Add a hidden one (the shortcuts are what matter)."""
    app = NSApplication.sharedApplication()
    main = app.mainMenu()
    if main is not None and main.itemWithTitle_("Edit") is not None:
        return
    if main is None:
        main = NSMenu.alloc().init()
        main.addItem_(NSMenuItem.alloc().initWithTitle_action_keyEquivalent_("Concha", None, ""))
        app.setMainMenu_(main)
    edit = NSMenu.alloc().initWithTitle_("Edit")
    for title, action, key in [
        ("Undo", "undo:", "z"),
        ("Cut", "cut:", "x"),
        ("Copy", "copy:", "c"),
        ("Paste", "paste:", "v"),
        ("Select All", "selectAll:", "a"),
    ]:
        edit.addItem_(NSMenuItem.alloc().initWithTitle_action_keyEquivalent_(title, action, key))
    item = NSMenuItem.alloc().initWithTitle_action_keyEquivalent_("Edit", None, "")
    item.setSubmenu_(edit)
    main.addItem_(item)


class SettingsController(NSObject):
    """Builds the window and reacts to its buttons."""

    def initWithPath_appPath_onSaved_(self, settings_path, app_path, on_saved):
        self = objc.super(SettingsController, self).init()
        if self is None:
            return None
        self.settings_path = settings_path
        self.app_path = app_path  # None when not running as the installed app
        self.on_saved = on_saved
        self.settings = cs.load_settings(settings_path)
        self._build()
        return self

    # -- building the window ----------------------------------------------------
    def _build(self) -> None:
        win = NSWindow.alloc().initWithContentRect_styleMask_backing_defer_(
            NSMakeRect(0, 0, WIDTH, HEIGHT),
            NSWindowStyleMaskTitled | NSWindowStyleMaskClosable,
            NSBackingStoreBuffered,
            False,
        )
        win.setTitle_("Concha Settings")
        win.setReleasedWhenClosed_(False)
        win.center()
        view = win.contentView()
        self.window = win

        view.addSubview_(_label("Word list", 20, 400, 420, 20, bold=True))
        view.addSubview_(_label(
            "Names and terms you want spelled your way (like Tomasz). "
            "One per line. Concha uses them to hear and spell these correctly.",
            20, 352, 420, 42, wrap=True))

        scroll = NSScrollView.alloc().initWithFrame_(NSMakeRect(20, 190, 420, 156))
        scroll.setHasVerticalScroller_(True)
        scroll.setBorderType_(2)  # a thin box around the text
        text = NSTextView.alloc().initWithFrame_(NSMakeRect(0, 0, 400, 156))
        text.setMinSize_((0, 156))
        text.setMaxSize_((1e7, 1e7))
        text.setVerticallyResizable_(True)
        text.setAutoresizingMask_(2)  # width follows the box
        text.textContainer().setWidthTracksTextView_(True)
        text.setRichText_(False)
        text.setFont_(NSFont.systemFontOfSize_(13))
        # Names must stay exactly as typed: no smart quotes, dashes or "corrections".
        text.setAutomaticQuoteSubstitutionEnabled_(False)
        text.setAutomaticDashSubstitutionEnabled_(False)
        text.setAutomaticSpellingCorrectionEnabled_(False)
        text.setAutomaticTextReplacementEnabled_(False)
        text.setString_("\n".join(self.settings["words"]))
        scroll.setDocumentView_(text)
        view.addSubview_(scroll)
        self.text = text

        view.addSubview_(_label("Speech language", 20, 150, 130, 20))
        popup = NSPopUpButton.alloc().initWithFrame_pullsDown_(NSMakeRect(155, 145, 285, 26), False)
        for name, code in cs.LANGUAGES:
            popup.addItemWithTitle_(name)
            if code == self.settings["language"]:
                popup.selectItemWithTitle_(name)
        view.addSubview_(popup)
        self.popup = popup
        view.addSubview_(_label(
            "Picking your language is a little faster than auto-detect.",
            155, 122, 285, 16, small=True))

        box = NSButton.alloc().initWithFrame_(NSMakeRect(20, 80, 420, 24))
        box.setButtonType_(SWITCH_BUTTON)
        box.setTitle_("Open Concha when I log in")
        if self.app_path:
            box.setState_(1 if cs.login_item_enabled() else 0)
        else:
            box.setEnabled_(False)
            view.addSubview_(_label(
                "Only works in the installed Concha app (not when run from Terminal).",
                40, 60, 400, 16, small=True))
        view.addSubview_(box)
        self.login_box = box

        save = NSButton.alloc().initWithFrame_(NSMakeRect(350, 14, 90, 32))
        save.setTitle_("Save")
        save.setBezelStyle_(NSBezelStyleRounded)
        save.setKeyEquivalent_("\r")
        save.setTarget_(self)
        save.setAction_("saveClicked:")
        view.addSubview_(save)

        cancel = NSButton.alloc().initWithFrame_(NSMakeRect(250, 14, 90, 32))
        cancel.setTitle_("Cancel")
        cancel.setBezelStyle_(NSBezelStyleRounded)
        cancel.setKeyEquivalent_("\x1b")
        cancel.setTarget_(self)
        cancel.setAction_("cancelClicked:")
        view.addSubview_(cancel)

    # -- buttons -------------------------------------------------------------------
    @objc.IBAction
    def saveClicked_(self, _sender):
        settings = {
            "language": cs.LANGUAGES[self.popup.indexOfSelectedItem()][1],
            "words": cs.parse_words(str(self.text.string())),
        }
        try:
            cs.save_settings(self.settings_path, settings)
            if self.app_path:
                cs.set_login_item(bool(self.login_box.state()), self.app_path)
        except OSError as e:
            print(f"Could not save settings: {e}", flush=True)
        self.on_saved(settings)
        self.window.close()

    @objc.IBAction
    def cancelClicked_(self, _sender):
        self.window.close()


def show_settings(settings_path, app_path, on_saved) -> None:
    """Open the settings window (or bring it to the front if it is already open)."""
    global _open_controller
    ensure_edit_menu()
    if _open_controller is not None and _open_controller.window.isVisible():
        controller = _open_controller
    else:
        controller = SettingsController.alloc().initWithPath_appPath_onSaved_(
            settings_path, app_path, on_saved
        )
        _open_controller = controller
    NSApplication.sharedApplication().activateIgnoringOtherApps_(True)
    controller.window.makeKeyAndOrderFront_(None)


if __name__ == "__main__":
    # Look at the window on its own (nothing is changed unless you press Save).
    import concha_dictate as d

    app = NSApplication.sharedApplication()
    show_settings(d.SUPPORT_DIR / "settings.json", None, lambda s: print("saved:", s))
    app.run()
    sys.exit(0)
