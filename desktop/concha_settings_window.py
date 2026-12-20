"""The Concha settings window (Mac): black, with a deep orange accent.

    .venv/bin/python desktop/concha_settings_window.py     # to look at it on its own

Opened from the menu-bar icon: "Settings...". Four tabs:
  General      speech language, open Concha when I log in, email mode, tighten up
  Words        names and terms Concha should spell your way
  Texting      drop the final period in texting apps (per-app switches)
  Corrections  "when Concha writes X, change it to Y", plus a "teach a word" button:
               say a word, see what Concha heard, type how you want it written
"""

import sys

import warnings

import objc
from AppKit import (
    NSAppearance,
    NSApplication,
    NSAttributedString,
    NSBackingStoreBuffered,
    NSButton,
    NSColor,
    NSFont,
    NSFontAttributeName,
    NSForegroundColorAttributeName,
    NSImage,
    NSImageView,
    NSMenu,
    NSMenuItem,
    NSMutableParagraphStyle,
    NSObject,
    NSParagraphStyleAttributeName,
    NSPopUpButton,
    NSScrollView,
    NSTableColumn,
    NSTableView,
    NSTextAlignmentCenter,
    NSTextField,
    NSTextView,
    NSView,
    NSWindow,
)
from Foundation import NSIndexSet, NSMakeRect
from PyObjCTools import AppHelper

import concha_dictate as d
import concha_settings as cs


warnings.filterwarnings("ignore", category=objc.ObjCPointerWarning)  # harmless colour notices


# ---- look ---------------------------------------------------------------------------
def _rgb(hex_color: str):
    r, g, b = (int(hex_color[i:i + 2], 16) / 255 for i in (1, 3, 5))
    return NSColor.colorWithSRGBRed_green_blue_alpha_(r, g, b, 1.0)


PALETTES = {
    "dark": dict(BLACK="#0A0A0B", PANEL="#17171A", PANEL_HI="#232328", LINE="#2E2E34",
                 TEXT="#F4F4F5", MUTED="#9A9AA3", ORANGE="#E8571A"),
    "light": dict(BLACK="#F7F5F2", PANEL="#FFFFFF", PANEL_HI="#ECE8E2", LINE="#DDD7CF",
                  TEXT="#1A1A1C", MUTED="#6B6760", ORANGE="#DB4F12"),
}
WHITE = _rgb("#FFFFFF")  # text on the orange buttons, in both themes
THEME = "dark"


def set_theme(name: str) -> str:
    """Pick the colors: "dark", "light", or "system" (follow the Mac). Returns the theme used.
    The colors are module-level names that the drawing code reads when it builds the window."""
    global THEME, BLACK, PANEL, PANEL_HI, LINE, TEXT, MUTED, ORANGE
    if name == "system":
        best = NSApplication.sharedApplication().effectiveAppearance().bestMatchFromAppearancesWithNames_(
            ["NSAppearanceNameAqua", "NSAppearanceNameDarkAqua"])
        name = "dark" if "Dark" in str(best) else "light"
    if name not in PALETTES:
        name = "dark"
    THEME = name
    colors = {key: _rgb(value) for key, value in PALETTES[name].items()}
    BLACK, PANEL, PANEL_HI, LINE = colors["BLACK"], colors["PANEL"], colors["PANEL_HI"], colors["LINE"]
    TEXT, MUTED, ORANGE = colors["TEXT"], colors["MUTED"], colors["ORANGE"]
    return name


set_theme("dark")  # until a window is opened with the user's choice

WIDTH, HEIGHT = 600, 640
HEADER, TABBAR, FOOTER = 96, 44, 68
PAGE_TOP = HEADER + TABBAR
PAGE_H = HEIGHT - PAGE_TOP - FOOTER
LOGO = d.ROOT / "assets" / "logo.png"
TABS = ["General", "Words", "Corrections", "Texting"]

_open_controller = None  # the one settings window that is open, if any


# ---- small building blocks -----------------------------------------------------------
def _font(size, bold=False):
    return NSFont.boldSystemFontOfSize_(size) if bold else NSFont.systemFontOfSize_(size)


def _styled(text, color, size=13, bold=False, center=False):
    attributes = {NSFontAttributeName: _font(size, bold), NSForegroundColorAttributeName: color}
    if center:  # without this, a button's text sits against its right edge
        style = NSMutableParagraphStyle.alloc().init()
        style.setAlignment_(NSTextAlignmentCenter)
        attributes[NSParagraphStyleAttributeName] = style
    return NSAttributedString.alloc().initWithString_attributes_(text, attributes)


def _label(text, x, y, w, h, size=13, color=None, bold=False, wrap=False):
    color = color if color is not None else TEXT
    make = NSTextField.wrappingLabelWithString_ if wrap else NSTextField.labelWithString_
    field = make(text)
    field.setFrame_(NSMakeRect(x, y, w, h))
    field.setFont_(_font(size, bold))
    field.setTextColor_(color)
    return field


def _button(title, x, y, w, h, target, action, primary=False):
    """A flat rounded button (orange for the main action, dark grey otherwise)."""
    b = NSButton.alloc().initWithFrame_(NSMakeRect(x, y, w, h))
    b.setBordered_(False)
    b.setAlignment_(NSTextAlignmentCenter)
    b.setWantsLayer_(True)
    b.layer().setCornerRadius_(8)
    b.layer().setBackgroundColor_((ORANGE if primary else PANEL_HI).CGColor())
    b.setAttributedTitle_(_styled(title, WHITE if primary else TEXT, 13, bold=True, center=True))
    b.setTarget_(target)
    b.setAction_(action)
    return b


def _set_button_title(button, title, primary=False):
    button.setAttributedTitle_(_styled(title, WHITE if primary else TEXT, 13, bold=True, center=True))


def _field(x, y, w, h, placeholder=""):
    f = NSTextField.alloc().initWithFrame_(NSMakeRect(x, y, w, h))
    f.setBordered_(False)
    f.setDrawsBackground_(True)
    f.setBackgroundColor_(PANEL_HI)
    f.setTextColor_(TEXT)
    f.setFont_(_font(13))
    f.setFocusRingType_(1)  # none
    f.setPlaceholderString_(placeholder)
    f.setWantsLayer_(True)
    f.layer().setCornerRadius_(7)
    return f


def _box(view):
    """Give a scroll view a rounded dark panel look."""
    view.setWantsLayer_(True)
    view.layer().setCornerRadius_(9)
    view.layer().setMasksToBounds_(True)
    view.layer().setBorderWidth_(1)
    view.layer().setBorderColor_(LINE.CGColor())


def _checkbox(page, title, on, y):
    """An orange tick box with a label, added to `page`. (A plain function, not a method of
    the window class: methods there are turned into Objective-C selectors and can't take
    extra inputs.)"""
    box = NSButton.alloc().initWithFrame_(NSMakeRect(26, y, 500, 24))
    box.setButtonType_(3)  # a checkbox
    box.setAttributedTitle_(_styled(title, TEXT))
    box.setContentTintColor_(ORANGE)
    box.setState_(1 if on else 0)
    page.addSubview_(box)
    return box


def _unticked(boxes):
    """The ids whose tick box is off (boxes is a dict of id -> tick box)."""
    return [key for key, box in boxes.items() if not box.state()]


def _text_area(x, y, w, h, text):
    scroll = NSScrollView.alloc().initWithFrame_(NSMakeRect(x, y, w, h))
    scroll.setHasVerticalScroller_(True)
    scroll.setBorderType_(0)
    scroll.setDrawsBackground_(False)
    _box(scroll)
    tv = NSTextView.alloc().initWithFrame_(NSMakeRect(0, 0, w - 4, h))
    tv.setMinSize_((0, h))
    tv.setMaxSize_((1e7, 1e7))
    tv.setVerticallyResizable_(True)
    tv.setAutoresizingMask_(2)  # width follows the box
    tv.textContainer().setWidthTracksTextView_(True)
    tv.setTextContainerInset_((8, 8))
    tv.setRichText_(False)
    tv.setFont_(_font(14))
    tv.setDrawsBackground_(True)
    tv.setBackgroundColor_(PANEL)
    tv.setTextColor_(TEXT)
    tv.setInsertionPointColor_(ORANGE)
    # Names must stay exactly as typed: no smart quotes, dashes or "corrections".
    tv.setAutomaticQuoteSubstitutionEnabled_(False)
    tv.setAutomaticDashSubstitutionEnabled_(False)
    tv.setAutomaticSpellingCorrectionEnabled_(False)
    tv.setAutomaticTextReplacementEnabled_(False)
    tv.setString_(text)
    scroll.setDocumentView_(tv)
    return scroll, tv


def ensure_edit_menu() -> None:
    """A menu-bar-only app has no Edit menu, so Cmd+C / Cmd+V would not work in the
    text boxes. Add a hidden one (the shortcuts are what matter)."""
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


# ---- the window -----------------------------------------------------------------------
class SettingsController(NSObject):
    """Builds the window and reacts to its buttons."""

    def initWithPath_appPath_onSaved_teacher_draft_(
        self, settings_path, app_path, on_saved, teacher, draft
    ):
        self = objc.super(SettingsController, self).init()
        if self is None:
            return None
        self.settings_path = settings_path
        self.app_path = app_path  # None when not running as the installed app
        self.on_saved = on_saved
        self.teacher = teacher  # the engine, for "teach a word" (None when run alone)
        self.settings = cs.load_settings(settings_path)
        # `draft` is what was on screen when the look was switched (nothing is saved yet).
        self.draft = draft or {}
        if draft:
            self.settings["language"] = draft["language"]
            self.settings["appearance"] = draft["appearance"]
            self.settings["email_mode"] = draft["email_mode"]
            self.settings["tighten"] = draft["tighten"]
            self.settings["drop_period"] = draft["drop_period"]
            self.settings["period_off"] = draft["period_off"]
        set_theme(self.settings["appearance"])
        self.rows = (
            [list(r) for r in draft["rows"]] if draft
            else [[f["heard"], f["write"]] for f in self.settings["corrections"]]
        )
        self.tab_index = 0
        self.teach_state = "idle"  # idle -> recording -> working -> idle
        self._build()
        return self

    # -- building ---------------------------------------------------------------
    def _build(self) -> None:
        win = NSWindow.alloc().initWithContentRect_styleMask_backing_defer_(
            NSMakeRect(0, 0, WIDTH, HEIGHT),
            1 | 2 | (1 << 15),  # titled, closable, content reaches under the title bar
            NSBackingStoreBuffered,
            False,
        )
        win.setTitlebarAppearsTransparent_(True)
        win.setTitleVisibility_(1)  # hide the title text
        win.setAppearance_(NSAppearance.appearanceNamed_(
            "NSAppearanceNameDarkAqua" if THEME == "dark" else "NSAppearanceNameAqua"))
        win.setBackgroundColor_(BLACK)
        win.setReleasedWhenClosed_(False)
        win.setDelegate_(self)
        win.center()
        self.window = win
        root = win.contentView()

        self._build_header(root)
        self._build_tabs(root)
        self.pages = [self._page_general(), self._page_words(), self._page_corrections(),
                      self._page_texting()]
        for page in self.pages:
            root.addSubview_(page)
        self._build_footer(root)
        self._select_tab(self.draft.get("tab", 0))

    def _build_header(self, root) -> None:
        tile = NSView.alloc().initWithFrame_(NSMakeRect(26, HEIGHT - 86, 52, 52))
        tile.setWantsLayer_(True)
        tile.layer().setCornerRadius_(13)
        tile.layer().setBackgroundColor_(PANEL.CGColor())
        tile.layer().setBorderWidth_(1)
        tile.layer().setBorderColor_(ORANGE.CGColor())
        root.addSubview_(tile)
        if LOGO.exists():
            logo = NSImageView.alloc().initWithFrame_(NSMakeRect(9, 9, 34, 34))
            image = NSImage.alloc().initWithContentsOfFile_(str(LOGO))
            image.setTemplate_(True)  # so it can be tinted: white on dark, dark on light
            logo.setImage_(image)
            logo.setContentTintColor_(TEXT)
            logo.setImageScaling_(3)  # shrink to fit, keep proportions
            tile.addSubview_(logo)
        root.addSubview_(_label("Concha", 92, HEIGHT - 62, 300, 30, size=24, bold=True))
        root.addSubview_(_label("Settings", 93, HEIGHT - 82, 300, 18, size=12, color=MUTED))
        line = NSView.alloc().initWithFrame_(NSMakeRect(0, HEIGHT - HEADER, WIDTH, 1))
        line.setWantsLayer_(True)
        line.layer().setBackgroundColor_(LINE.CGColor())
        root.addSubview_(line)

    def _build_tabs(self, root) -> None:
        self.tab_buttons = []
        x = 22
        for i, name in enumerate(TABS):
            width = 34 + 9 * len(name)
            b = NSButton.alloc().initWithFrame_(
                NSMakeRect(x, HEIGHT - PAGE_TOP + 4, width, 32))
            b.setBordered_(False)
            b.setAlignment_(NSTextAlignmentCenter)
            b.setTag_(i)
            b.setTarget_(self)
            b.setAction_("tabClicked:")
            root.addSubview_(b)
            self.tab_buttons.append(b)
            x += width + 6
        # the orange bar under the selected tab
        self.underline = NSView.alloc().initWithFrame_(NSMakeRect(0, HEIGHT - PAGE_TOP + 2, 10, 3))
        self.underline.setWantsLayer_(True)
        self.underline.layer().setBackgroundColor_(ORANGE.CGColor())
        self.underline.layer().setCornerRadius_(1.5)
        root.addSubview_(self.underline)

    def _build_footer(self, root) -> None:
        line = NSView.alloc().initWithFrame_(NSMakeRect(0, FOOTER, WIDTH, 1))
        line.setWantsLayer_(True)
        line.layer().setBackgroundColor_(LINE.CGColor())
        root.addSubview_(line)
        # moon (in dark mode) or sun (in light mode): one click flips the look at once
        dark = THEME == "dark"
        toggle = _button("", 24, 16, 40, 36, self, "toggleLook:")
        toggle.setAttributedTitle_(_styled("\u263E" if dark else "\u2600", ORANGE, 19, bold=True, center=True))
        toggle.setToolTip_("Switch to light mode" if dark else "Switch to dark mode")
        root.addSubview_(toggle)
        save = _button("Save", WIDTH - 24 - 110, 16, 110, 36, self, "saveClicked:", primary=True)
        save.setKeyEquivalent_("\r")
        cancel = _button("Cancel", WIDTH - 24 - 110 - 10 - 100, 16, 100, 36, self, "cancelClicked:")
        cancel.setKeyEquivalent_("\x1b")
        root.addSubview_(save)
        root.addSubview_(cancel)

    def _new_page(self):
        return NSView.alloc().initWithFrame_(NSMakeRect(0, FOOTER + 1, WIDTH, PAGE_H))

    def _page_general(self):
        page = self._new_page()
        h = PAGE_H
        page.addSubview_(_label("Speech language", 26, h - 48, 400, 20, bold=True))
        page.addSubview_(_label(
            "Telling Concha your language is a little faster than letting it guess.",
            26, h - 72, 548, 18, size=12, color=MUTED))
        popup = NSPopUpButton.alloc().initWithFrame_pullsDown_(NSMakeRect(26, h - 112, 300, 30), False)
        for name, code in cs.LANGUAGES:
            popup.addItemWithTitle_(name)
            if code == self.settings["language"]:
                popup.selectItemWithTitle_(name)
        page.addSubview_(popup)
        self.popup = popup

        page.addSubview_(_label("Startup", 26, h - 176, 400, 20, bold=True))
        box = NSButton.alloc().initWithFrame_(NSMakeRect(26, h - 210, 400, 24))
        box.setButtonType_(3)  # a checkbox
        box.setAttributedTitle_(_styled("Open Concha when I log in", TEXT))
        box.setContentTintColor_(ORANGE)
        if self.app_path:
            box.setState_(1 if cs.login_item_enabled() else 0)
        else:
            box.setEnabled_(False)
            page.addSubview_(_label(
                "Only works in the installed Concha app (not when run from Terminal).",
                48, h - 232, 500, 16, size=11, color=MUTED))
        page.addSubview_(box)
        self.login_box = box

        page.addSubview_(_label("Cleanup", 26, h - 266, 400, 20, bold=True))
        self.email_box = _checkbox(
            page, "Format as an email in email apps", self.settings["email_mode"], h - 300)
        page.addSubview_(_label(
            "Greeting, paragraphs and sign-off on their own lines. Only the app's name is used.",
            48, h - 322, 520, 16, size=11, color=MUTED))
        self.tighten_box = _checkbox(
            page, "Tighten up sentences", self.settings["tighten"], h - 354)
        page.addSubview_(_label(
            "Shortens wordy or repeating speech. Keeps every fact, name, number and request.",
            48, h - 376, 520, 16, size=11, color=MUTED))
        return page

    def _page_texting(self):
        page = self._new_page()
        h = PAGE_H
        page.addSubview_(_label("Texting", 26, h - 48, 400, 20, bold=True))
        self.drop_period_box = _checkbox(
            page, "Drop the final period in texts", self.settings["drop_period"], h - 84)
        page.addSubview_(_label(
            "A period at the very end of a text can read as cold. ? and ! stay, and so do periods "
            "inside the message. Pick the apps where it applies:",
            48, h - 130, 520, 40, size=12, color=MUTED, wrap=True))
        self.period_boxes = {}
        y = h - 172
        for app_id, name, _bundles, _needles in cs.TEXT_APPS:
            self.period_boxes[app_id] = _checkbox(
                page, name, app_id not in self.settings["period_off"], y)
            y -= 34
        return page

    def _page_words(self):
        page = self._new_page()
        h = PAGE_H
        page.addSubview_(_label("Your word list", 26, h - 48, 400, 20, bold=True))
        page.addSubview_(_label(
            "Names and terms you want spelled your way, one per line (like Tomasz or a street "
            "name). Concha uses them to hear and spell these correctly.",
            26, h - 96, 548, 40, size=12, color=MUTED, wrap=True))
        scroll, text = _text_area(
            26, 24, 548, h - 120,
            self.draft.get("words_text", "\n".join(self.settings["words"])))
        page.addSubview_(scroll)
        self.words_text = text
        return page

    def _page_corrections(self):
        page = self._new_page()
        h = PAGE_H
        page.addSubview_(_label("Corrections", 26, h - 48, 400, 20, bold=True))
        page.addSubview_(_label(
            "When Concha writes the left word, it changes it to the right one. "
            "Example: Zack becomes Zach. Double-click a cell to edit it.",
            26, h - 96, 548, 40, size=12, color=MUTED, wrap=True))

        # the table
        table_h = 136
        scroll = NSScrollView.alloc().initWithFrame_(NSMakeRect(26, h - 104 - table_h, 548, table_h))
        scroll.setHasVerticalScroller_(True)
        scroll.setBorderType_(0)
        scroll.setDrawsBackground_(False)
        _box(scroll)
        table = NSTableView.alloc().initWithFrame_(NSMakeRect(0, 0, 548, table_h))
        for ident, title in (("heard", "When Concha writes"), ("write", "Change it to")):
            col = NSTableColumn.alloc().initWithIdentifier_(ident)
            col.headerCell().setStringValue_(title)
            col.setWidth_(270)
            col.setEditable_(True)
            table.addTableColumn_(col)
        table.setBackgroundColor_(PANEL)
        table.setGridColor_(LINE)
        table.setRowHeight_(26)
        table.setUsesAlternatingRowBackgroundColors_(False)
        table.setDataSource_(self)
        table.setDelegate_(self)
        scroll.setDocumentView_(table)
        page.addSubview_(scroll)
        self.table = table

        row_y = h - 104 - table_h - 42
        page.addSubview_(_button("+  Add", 26, row_y, 90, 30, self, "addRow:"))
        page.addSubview_(_button("\u2212  Remove", 124, row_y, 100, 30, self, "removeRow:"))

        # teach a word
        panel_h = 124
        panel = NSView.alloc().initWithFrame_(NSMakeRect(26, 12, 548, panel_h))
        panel.setWantsLayer_(True)
        panel.layer().setCornerRadius_(10)
        panel.layer().setBackgroundColor_(PANEL.CGColor())
        panel.layer().setBorderWidth_(1)
        panel.layer().setBorderColor_(LINE.CGColor())
        panel.addSubview_(_label("Teach Concha a word", 16, 94, 300, 20, bold=True))
        self.teach_button = _button("\u25CF  Record a word", 16, 52, 160, 32, self,
                                    "teachClicked:", primary=True)
        panel.addSubview_(self.teach_button)
        self.teach_status = _label(
            "Say a word, then type how you want it written.", 188, 58, 350, 20,
            size=12, color=MUTED)
        panel.addSubview_(self.teach_status)
        self.heard_field = _field(16, 14, 190, 28, "What Concha heard")
        self.write_field = _field(244, 14, 190, 28, "Write it as...")
        arrow = _label("\u2192", 212, 16, 24, 24, size=16, color=ORANGE, bold=True)
        self.add_taught = _button("Add", 444, 12, 88, 32, self, "addTaught:", primary=True)
        self.teach_row = [self.heard_field, self.write_field, arrow, self.add_taught]
        for view in self.teach_row:
            panel.addSubview_(view)
        self._enable_teach_row(False)
        if self.teacher is None:
            self.teach_button.setEnabled_(False)
            self.teach_status.setStringValue_("Available in the Concha menu-bar app.")
        page.addSubview_(panel)
        return page

    # -- tabs --------------------------------------------------------------------
    def _select_tab(self, index: int) -> None:
        self.tab_index = index
        for i, page in enumerate(self.pages):
            page.setHidden_(i != index)
        for i, b in enumerate(self.tab_buttons):
            b.setAttributedTitle_(
                _styled(TABS[i], TEXT if i == index else MUTED, 14, bold=(i == index), center=True))
        sel = self.tab_buttons[index].frame()
        self.underline.setFrame_(
            NSMakeRect(sel.origin.x + 8, HEIGHT - PAGE_TOP + 2, sel.size.width - 16, 3))

    @objc.IBAction
    def tabClicked_(self, sender):
        self._select_tab(int(sender.tag()))

    # -- the corrections table (the table asks us for its data) ---------------------
    def numberOfRowsInTableView_(self, _table):
        return len(self.rows)

    def tableView_objectValueForTableColumn_row_(self, _table, column, row):
        return self.rows[row][0 if str(column.identifier()) == "heard" else 1]

    def tableView_setObjectValue_forTableColumn_row_(self, _table, value, column, row):
        self.rows[row][0 if str(column.identifier()) == "heard" else 1] = str(value)

    @objc.IBAction
    def addRow_(self, _sender):
        self.rows.append(["", ""])
        self.table.reloadData()
        last = len(self.rows) - 1
        self.table.selectRowIndexes_byExtendingSelection_(NSIndexSet.indexSetWithIndex_(last), False)
        self.table.editColumn_row_withEvent_select_(0, last, None, True)

    @objc.IBAction
    def removeRow_(self, _sender):
        row = self.table.selectedRow()
        if 0 <= row < len(self.rows):
            del self.rows[row]
            self.table.reloadData()

    # -- teach a word -----------------------------------------------------------
    def _enable_teach_row(self, on: bool) -> None:
        """The "heard -> write it as" row is dimmed until a word has been recorded."""
        for view in self.teach_row:
            view.setAlphaValue_(1.0 if on else 0.35)
            view.setEnabled_(on)

    @objc.IBAction
    def teachClicked_(self, _sender):
        if self.teach_state == "idle":
            problem = self.teacher.teach_start()
            if problem:
                self.teach_status.setStringValue_(problem)
                return
            self.teach_state = "recording"
            _set_button_title(self.teach_button, "\u25A0  Stop", primary=True)
            self.teach_status.setStringValue_("Listening... say the word, then press Stop.")
            self._enable_teach_row(False)
        elif self.teach_state == "recording":
            self.teach_state = "working"
            self.teach_button.setEnabled_(False)
            self.teach_status.setStringValue_("Working out what I heard...")
            self.teacher.teach_stop(lambda text: AppHelper.callAfter(self._teach_finished, text))

    def _teach_finished(self, text: str) -> None:
        self.teach_state = "idle"
        self.teach_button.setEnabled_(True)
        _set_button_title(self.teach_button, "\u25CF  Record a word", primary=True)
        if text:
            self.heard_field.setStringValue_(text)
            self.write_field.setStringValue_("")
            self._enable_teach_row(True)
            self.teach_status.setStringValue_("Here's what I heard. Type how you want it written.")
            self.window.makeFirstResponder_(self.write_field)
        else:
            self.teach_status.setStringValue_(
                "I didn't catch anything. Try again a little closer to the microphone.")

    @objc.IBAction
    def addTaught_(self, _sender):
        heard = str(self.heard_field.stringValue()).strip()
        write = str(self.write_field.stringValue()).strip()
        if heard and write and heard != write:
            self.rows.append([heard, write])
            self.table.reloadData()
            self.teach_status.setStringValue_(f"Added: {heard} \u2192 {write}. Press Save to keep it.")
            self.heard_field.setStringValue_("")
            self.write_field.setStringValue_("")
            self._enable_teach_row(False)

    # -- changing the look: takes effect AND is remembered at once (no Save needed) ------
    @objc.IBAction
    def toggleLook_(self, _sender):
        self.window.makeFirstResponder_(None)  # finish any cell being edited
        new_look = "light" if THEME == "dark" else "dark"
        try:  # remember it now; the rest of the settings are left exactly as saved
            saved = cs.load_settings(self.settings_path)
            saved["appearance"] = new_look
            cs.save_settings(self.settings_path, saved)
        except OSError as e:
            print(f"Could not remember the look: {e}", flush=True)
        draft = {
            "language": cs.LANGUAGES[self.popup.indexOfSelectedItem()][1],
            "words_text": str(self.words_text.string()),
            "rows": [list(r) for r in self.rows],
            "appearance": new_look,
            "email_mode": bool(self.email_box.state()),
            "tighten": bool(self.tighten_box.state()),
            "drop_period": bool(self.drop_period_box.state()),
            "period_off": _unticked(self.period_boxes),
            "tab": self.tab_index,
        }
        AppHelper.callAfter(self._rebuild_with, draft)

    def _rebuild_with(self, draft) -> None:
        """Open a fresh window in the new look, in the same place with the same contents."""
        global _open_controller
        new = SettingsController.alloc().initWithPath_appPath_onSaved_teacher_draft_(
            self.settings_path, self.app_path, self.on_saved, self.teacher, draft
        )
        new.window.setFrameOrigin_(self.window.frame().origin)
        _open_controller = new
        old = self.window
        new.window.makeKeyAndOrderFront_(None)
        old.close()

    # -- save / cancel / close -------------------------------------------------------
    @objc.IBAction
    def saveClicked_(self, _sender):
        self.window.makeFirstResponder_(None)  # finish any cell being edited
        settings = {
            "language": cs.LANGUAGES[self.popup.indexOfSelectedItem()][1],
            "words": cs.parse_words(str(self.words_text.string())),
            "corrections": cs.parse_corrections(self.rows),
            "appearance": self.settings["appearance"],  # changed with the moon/sun button
            "email_mode": bool(self.email_box.state()),
            "tighten": bool(self.tighten_box.state()),
            "drop_period": bool(self.drop_period_box.state()),
            "period_off": _unticked(self.period_boxes),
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

    def windowWillClose_(self, _notification):
        # If the window is closed while listening, stop the microphone quietly.
        if self.teach_state == "recording" and self.teacher is not None:
            self.teacher.teach_stop(lambda _text: None)
        self.teach_state = "idle"


def show_settings(settings_path, app_path, on_saved, teacher=None) -> None:
    """Open the settings window (or bring it to the front if it is already open)."""
    global _open_controller
    ensure_edit_menu()
    if _open_controller is not None and _open_controller.window.isVisible():
        controller = _open_controller
    else:
        controller = SettingsController.alloc().initWithPath_appPath_onSaved_teacher_draft_(
            settings_path, app_path, on_saved, teacher, None
        )
        _open_controller = controller
    NSApplication.sharedApplication().activateIgnoringOtherApps_(True)
    controller.window.makeKeyAndOrderFront_(None)


if __name__ == "__main__":
    # Look at the window on its own (nothing is changed unless you press Save).
    from AppKit import NSApplicationActivationPolicyAccessory

    app = NSApplication.sharedApplication()
    app.setActivationPolicy_(NSApplicationActivationPolicyAccessory)
    show_settings(d.SUPPORT_DIR / "settings.json", None, lambda s: print("saved:", s))
    app.run()
    sys.exit(0)
