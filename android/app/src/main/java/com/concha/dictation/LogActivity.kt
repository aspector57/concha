package com.concha.dictation

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The dictation log screen (look saved in design/mockups/05-dictation-log.webp): look back over the day,
 * flag the ones that were wrong, add a note, copy a report to paste into a chat.
 */
class LogActivity : Activity() {

    private val orange = Ui.orange
    private val d = { v: Int -> Ui.dp(this, v) }
    private var flaggedOnly = false
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private lateinit var flaggedButton: Button

    // Friendly names for common apps. Anything else is looked up on the phone, then shortened.
    private val knownApps = mapOf(
        "com.google.android.gm" to "Gmail", "com.microsoft.office.outlook" to "Outlook",
        "com.samsung.android.email.provider" to "Samsung Email", "com.google.android.apps.messaging" to "Messages",
        "com.samsung.android.messaging" to "Messages", "com.Slack" to "Slack", "com.whatsapp" to "WhatsApp",
        "org.telegram.messenger" to "Telegram", "com.google.android.keep" to "Keep",
        "com.sec.android.app.sbrowser" to "Samsung Internet", "com.android.chrome" to "Chrome",
        "com.google.android.apps.docs" to "Docs", "com.samsung.android.app.notes" to "Samsung Notes",
        "com.facebook.orca" to "Messenger", "com.instagram.android" to "Instagram",
        "com.discord" to "Discord", "com.microsoft.teams" to "Teams", "com.google.android.apps.chat" to "Chat"
    )

    private fun appName(pkg: String): String {
        knownApps[pkg]?.let { return it }
        try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            return packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) { /* Android may hide other apps from us; fall through */ }
        return if (pkg == "unknown" || pkg.isBlank()) "unknown app"
               else pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.bg
        window.navigationBarColor = Ui.bg

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(20), d(4), d(20), d(24))
        }
        summary = Ui.body(this, "", 15f).apply { setPadding(0, 0, 0, d(12)) }
        column.addView(summary)

        // Pill buttons that wrap onto a second line if needed.
        val pills = FlowLayout(this, d(8))
        pills.addView(Ui.outlineButton(this, "Copy all").apply { setOnClickListener { copy(false) } })
        pills.addView(Ui.outlineButton(this, "Copy flagged").apply { setOnClickListener { copy(true) } })
        flaggedButton = Ui.outlineButton(this, "Flagged only").apply {
            setOnClickListener { flaggedOnly = !flaggedOnly; refresh() }
        }
        pills.addView(flaggedButton)
        pills.addView(Ui.outlineButton(this, "Clear log").apply { setOnClickListener { confirmClear() } })
        column.addView(pills, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(16) })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(list)

        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bg) }
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(d(20), d(24), d(20), d(12))
            addView(Ui.icon(this@LogActivity, R.drawable.ic_back, Color.WHITE, 26).apply {
                setPadding(d(4), d(4), d(4), d(4)); setOnClickListener { finish() }
            })
            addView(TextView(this@LogActivity).apply {
                text = "Dictation log"; textSize = 28f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                setPadding(d(14), 0, 0, 0)
            })
        })
        page.addView(ScrollView(this).apply { addView(column) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val all = DictationLog.all(this)
        val shown = if (flaggedOnly) all.filter { it.flagged } else all
        flaggedButton.text = if (flaggedOnly) "Show all" else "Flagged only"
        summary.text = if (!Settings.logOn(this))
            "The log is off. Turn it on in Settings, then tap Save. ${all.size} saved so far."
        else "${all.size} saved, ${all.count { it.flagged }} flagged. Text only, only on this phone."

        list.removeAllViews()
        if (shown.isEmpty()) {
            list.addView(Ui.body(this, if (all.isEmpty()) "Nothing yet. Dictate with the floating logo and it shows up here."
                                      else "No flagged entries.", 15f))
            return
        }
        val fmt = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        for (e in shown) list.addView(card(e, fmt))
    }

    private fun card(e: DictationLog.Entry, fmt: SimpleDateFormat): View {
        val card = if (e.flagged) Ui.card(this, Color.parseColor("#2A1A12"), orange) else Ui.card(this)
        val header = TextView(this).apply {
            text = fmt.format(Date(e.time)) + " | " + appName(e.app) + (if (e.emailMode) " | email mode" else "")
            textSize = 15f; setTextColor(Ui.muted)
        }
        val flag = TextView(this).apply {
            text = "FLAGGED"; textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
            background = Ui.shape(this@LogActivity, orange, 12)
            setPadding(d(12), d(5), d(12), d(5))
        }
        card.addView(Ui.row(this, header, if (e.flagged) flag else null))
        card.addView(Ui.body(this, "Whisper heard", 14f).apply { setPadding(0, d(12), 0, 0) })
        card.addView(Ui.body(this, e.heard, 16f, Color.parseColor("#B5B5BE")))
        card.addView(Ui.body(this, "Concha typed", 14f).apply { setPadding(0, d(12), 0, 0) })
        card.addView(Ui.body(this, e.typed, 17f, Color.WHITE))
        if (!e.cleaned) card.addView(Ui.body(this, "(not cleaned up)", 13f).apply { setPadding(0, d(4), 0, 0) })
        if (e.note.isNotBlank()) card.addView(Ui.body(this, e.note, 17f, orange).apply { setPadding(0, d(10), 0, 0) })

        val buttons = FlowLayout(this, d(8)).apply { setPadding(0, d(14), 0, 0) }
        buttons.addView(Ui.outlineButton(this, if (e.flagged) "Unflag" else "Flag as wrong").apply {
            setOnClickListener { DictationLog.update(this@LogActivity, e.id, !e.flagged, e.note); refresh() }
        })
        buttons.addView(Ui.outlineButton(this, if (e.note.isBlank()) "Add a note" else "Edit note").apply {
            setOnClickListener { editNote(e) }
        })
        buttons.addView(Ui.outlineButton(this, "Fix a word").apply { setOnClickListener { fixWord(e) } })
        card.addView(buttons)
        return card
    }

    /**
     * Teach from the log: pick the wrong word or phrase Concha typed, say how it should be written, and it is
     * added to Corrections (applied to future dictations, not to this old entry).
     */
    private fun fixWord(e: DictationLog.Entry) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(24), d(8), d(24), 0) }
        box.addView(TextView(this).apply { text = "Concha typed:\n${e.typed}"; textSize = 14f; setPadding(0, 0, 0, d(8)) })
        val wrong = EditText(this).apply { hint = "The wrong word, as typed"; setSingleLine(true) }
        val right = EditText(this).apply { hint = "How it should be written"; setSingleLine(true) }
        box.addView(wrong); box.addView(right)
        AlertDialog.Builder(this).setTitle("Fix a word").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val from = wrong.text.toString().trim()
                val to = right.text.toString().trim()
                when {
                    from.isEmpty() || to.isEmpty() ->
                        Toast.makeText(this, "Fill in both boxes.", Toast.LENGTH_SHORT).show()
                    from == to ->
                        Toast.makeText(this, "Those are the same, nothing to fix.", Toast.LENGTH_SHORT).show()
                    !e.typed.contains(from, ignoreCase = true) ->
                        Toast.makeText(this, "\"$from\" isn't in that sentence. Copy it exactly as typed.", Toast.LENGTH_LONG).show()
                    else -> {
                        // Replace any older correction for the same word, then add the new one.
                        val kept = Settings.correctionsText(this).lines().filter { line ->
                            line.isNotBlank() && !line.substringBefore("->").trim().equals(from, ignoreCase = true)
                        }
                        Settings.setCorrectionsText(this, (kept + "$from -> $to").joinToString("\n"))
                        Toast.makeText(this, "Added: $from -> $to. It applies to future dictations.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun editNote(e: DictationLog.Entry) {
        val field = EditText(this).apply {
            setText(e.note); hint = "What should it have been?"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(this).setTitle("Note").setView(field)
            .setPositiveButton("Save") { _, _ ->
                val note = field.text.toString().trim()
                // Writing a note also flags it, since a note means "this one needs a look".
                DictationLog.update(this, e.id, e.flagged || note.isNotEmpty(), note); refresh()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun copy(flaggedOnlyReport: Boolean) {
        val entries = DictationLog.all(this).filter { !flaggedOnlyReport || it.flagged }.reversed()
        if (entries.isEmpty()) { Toast.makeText(this, "Nothing to copy.", Toast.LENGTH_SHORT).show(); return }
        val title = if (flaggedOnlyReport) "CONCHA DICTATION LOG: flagged" else "CONCHA DICTATION LOG: everything"
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha log", DictationLog.report(entries, title) { appName(it) }))
        Toast.makeText(this, "Copied ${entries.size} entries", Toast.LENGTH_SHORT).show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle("Clear the log?").setMessage("This deletes every saved entry. It cannot be undone.")
            .setPositiveButton("Clear") { _, _ -> DictationLog.clear(this); refresh() }
            .setNegativeButton("Cancel", null).show()
    }
}
