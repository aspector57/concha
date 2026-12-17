package com.concha.dictation

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The dictation log: one line per dictation made with the floating button, kept only on this phone.
 * Off until the owner turns it on in Settings. It stores TEXT only (what Whisper heard and what Concha
 * typed), never audio, and it never reads what you type yourself. Entries older than 14 days are
 * deleted automatically.
 */
object DictationLog {

    /** One logged dictation. [flagged] and [note] are set by the owner on the log screen. */
    data class Entry(val id: Long, val time: Long, val app: String, val model: String,
                     val emailMode: Boolean, val heard: String, val typed: String, val cleaned: Boolean,
                     val flagged: Boolean, val note: String)

    private const val KEEP_DAYS = 14

    private fun file(c: Context) = File(c.applicationContext.filesDir, "dictation_log.jsonl")

    /** Saves one dictation, but only if the log is switched on. [app] is the front app's package name. */
    @Synchronized
    fun add(c: Context, outcome: Outcome, app: String?) {
        if (!Settings.logOn(c)) return
        val text = outcome.text ?: return
        val now = System.currentTimeMillis()
        val json = JSONObject()
            .put("id", now).put("time", now).put("app", app ?: "unknown").put("model", outcome.model)
            .put("email", outcome.emailApp != null).put("heard", outcome.raw).put("typed", text)
            .put("cleaned", outcome.cleaned).put("flagged", false).put("note", "")
        file(c).appendText(json.toString() + "\n")
        prune(c)
    }

    /** All entries, newest first. */
    @Synchronized
    fun all(c: Context): List<Entry> {
        val f = file(c)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            try {
                val j = JSONObject(line)
                Entry(j.getLong("id"), j.getLong("time"), j.optString("app"), j.optString("model"),
                    j.optBoolean("email"), j.optString("heard"), j.optString("typed"),
                    j.optBoolean("cleaned"), j.optBoolean("flagged"), j.optString("note"))
            } catch (e: Exception) { null }
        }.sortedByDescending { it.time }
    }

    /** Changes the flag and/or note on one entry. */
    @Synchronized
    fun update(c: Context, id: Long, flagged: Boolean, note: String) {
        val f = file(c)
        if (!f.exists()) return
        val lines = f.readLines().map { line ->
            try {
                val j = JSONObject(line)
                if (j.getLong("id") == id) j.put("flagged", flagged).put("note", note).toString() else line
            } catch (e: Exception) { line }
        }
        f.writeText(lines.joinToString("\n") + "\n")
    }

    @Synchronized
    fun clear(c: Context) { file(c).delete() }

    /** Drops entries older than [KEEP_DAYS] days. */
    private fun prune(c: Context) {
        val f = file(c)
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600 * 1000
        val kept = f.readLines().filter { line ->
            try { JSONObject(line).getLong("time") >= cutoff } catch (e: Exception) { false }
        }
        f.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n") + "\n")
    }

    /** A readable report of [entries], ready to paste into a chat. */
    fun report(entries: List<Entry>, title: String, nameOf: (String) -> String = { it }): String {
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder("$title (${entries.size})\n")
        for ((i, e) in entries.withIndex()) {
            sb.append("\n${i + 1}. ${fmt.format(Date(e.time))}  app: ${nameOf(e.app)}  model: ${e.model}")
            if (e.emailMode) sb.append("  (email mode)")
            if (e.flagged) sb.append("  [FLAGGED]")
            sb.append("\n   Whisper heard: ${e.heard}\n   Concha typed:  ${e.typed}")
            if (!e.cleaned) sb.append("\n   (not cleaned up)")
            if (e.note.isNotBlank()) sb.append("\n   My note: ${e.note}")
            sb.append("\n")
        }
        return sb.toString()
    }
}
