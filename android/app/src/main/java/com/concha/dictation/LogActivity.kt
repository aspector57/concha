package com.concha.dictation

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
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

/** The dictation log screen: look back over the day, flag the ones that were wrong, copy a report. */
class LogActivity : Activity() {

    private val orange = Color.parseColor("#E8571A")
    private val muted = Color.parseColor("#9A9AA3")
    private var flaggedOnly = false
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 60)
            setBackgroundColor(Color.parseColor("#14141A"))
        }
        column.addView(TextView(this).apply {
            text = "Dictation log"; textSize = 24f; setTextColor(Color.WHITE)
        })
        summary = TextView(this).apply { textSize = 14f; setTextColor(muted); setPadding(0, 8, 0, 16) }
        column.addView(summary)

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(button("Copy all") { copy(false) }, weight())
        bar.addView(button("Copy flagged") { copy(true) }, weight())
        column.addView(bar)
        val bar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val only = button("Show flagged only") { }
        only.setOnClickListener {
            flaggedOnly = !flaggedOnly
            only.text = if (flaggedOnly) "Show all" else "Show flagged only"
            refresh()
        }
        bar2.addView(only, weight())
        bar2.addView(button("Clear log") { confirmClear() }, weight())
        column.addView(bar2)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 16, 0, 0) }
        column.addView(list)
        column.addView(button("Back") { finish() })
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#14141A")); addView(column) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun weight() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        .apply { setMargins(6, 6, 6, 6) }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#2E2E34"))
        setOnClickListener { onClick() }
    }

    private fun refresh() {
        val all = DictationLog.all(this)
        val shown = if (flaggedOnly) all.filter { it.flagged } else all
        val state = if (Settings.logOn(this)) "The log is ON." else "The log is OFF: turn it on in Settings."
        summary.text = "$state ${all.size} saved, ${all.count { it.flagged }} flagged. " +
            "Only the text, only on this phone. Entries older than 14 days are deleted."
        list.removeAllViews()
        if (shown.isEmpty()) {
            list.addView(TextView(this).apply {
                text = if (all.isEmpty()) "Nothing yet. Dictate with the floating logo and it shows up here."
                       else "No flagged entries."
                setTextColor(muted); textSize = 15f
            })
            return
        }
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm:ss", Locale.getDefault())
        for (e in shown) list.addView(card(e, fmt))
    }

    private fun card(e: DictationLog.Entry, fmt: SimpleDateFormat): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(24, 20, 24, 20)
            setBackgroundColor(if (e.flagged) Color.parseColor("#3A2418") else Color.parseColor("#1E1E26"))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 8) }
        }
        box.addView(TextView(this).apply {
            text = fmt.format(Date(e.time)) + "  |  " + e.app + (if (e.emailMode) "  |  email mode" else "")
            textSize = 12f; setTextColor(muted)
        })
        box.addView(TextView(this).apply {
            text = "Whisper heard:\n${e.heard}"; textSize = 14f; setTextColor(Color.parseColor("#C8C8D0")); setPadding(0, 8, 0, 4)
        })
        box.addView(TextView(this).apply {
            text = "Concha typed:\n${e.typed}"; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, 4, 0, 4)
        })
        if (e.note.isNotBlank()) box.addView(TextView(this).apply {
            text = "My note: ${e.note}"; textSize = 14f; setTextColor(orange)
        })
        box.addView(button(if (e.flagged) "Unflag" else "Flag as wrong") {
            DictationLog.update(this, e.id, !e.flagged, e.note); refresh()
        })
        box.addView(button(if (e.note.isBlank()) "Add a note" else "Edit note") { editNote(e) })
        return box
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
        cm.setPrimaryClip(ClipData.newPlainText("Concha log", DictationLog.report(entries, title)))
        Toast.makeText(this, "Copied ${entries.size} entries", Toast.LENGTH_SHORT).show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle("Clear the log?").setMessage("This deletes every saved entry. It cannot be undone.")
            .setPositiveButton("Clear") { _, _ -> DictationLog.clear(this); refresh() }
            .setNegativeButton("Cancel", null).show()
    }
}
