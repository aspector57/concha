package com.concha.dictation

import android.content.Context

/** Everything you can change in Concha's settings, saved privately on the phone. */
object Settings {

    // (what you see, what Whisper is told). Empty means "work out the language yourself".
    val LANGUAGES = listOf(
        "English" to "en", "Spanish" to "es", "French" to "fr", "German" to "de",
        "Italian" to "it", "Portuguese" to "pt", "Dutch" to "nl", "Polish" to "pl",
        "Auto-detect" to ""
    )
    // Names match the downloads. ".en" models are English-only, usually a bit better at English.
    val MODELS = listOf("base", "base.en", "small", "small.en")

    // Which Android microphone preset to use. "voice" is tuned for speech; "unprocessed" is raw.
    val MIC_SOURCES = listOf("standard" to "Standard", "voice" to "Voice recognition", "unprocessed" to "Unprocessed")

    private fun prefs(c: Context) = c.getSharedPreferences("concha", Context.MODE_PRIVATE)

    fun model(c: Context): String =
        prefs(c).getString("model", "base").takeIf { it in MODELS } ?: "base"
    fun setModel(c: Context, v: String) = prefs(c).edit().putString("model", v).apply()

    fun micSource(c: Context): String =
        prefs(c).getString("mic", "standard").takeIf { v -> MIC_SOURCES.any { it.first == v } } ?: "standard"
    fun setMicSource(c: Context, v: String) = prefs(c).edit().putString("mic", v).apply()

    /** Email mode: tell Claude the email app's name so it can lay the text out as an email. On by default. */
    fun emailMode(c: Context): Boolean = prefs(c).getBoolean("email_mode", true)
    fun setEmailMode(c: Context, on: Boolean) = prefs(c).edit().putBoolean("email_mode", on).apply()

    /** "Tighten up sentences": Claude shortens wordy dictation. OFF until the owner turns it on. */
    fun tighten(c: Context): Boolean = prefs(c).getBoolean("tighten", false)
    fun setTighten(c: Context, on: Boolean) = prefs(c).edit().putBoolean("tighten", on).apply()

    /** Texting apps: drop the period at the very end of a message. On by default. */
    fun dropPeriod(c: Context): Boolean = prefs(c).getBoolean("drop_period", true)
    fun setDropPeriod(c: Context, on: Boolean) = prefs(c).edit().putBoolean("drop_period", on).apply()
    /** The ids (see TextingApps) of the texting apps where the owner turned it back off. */
    fun periodOff(c: Context): Set<String> =
        (prefs(c).getString("period_off", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
    fun setPeriodOff(c: Context, ids: List<String>) = prefs(c).edit().putString("period_off", ids.joinToString(",")).apply()

    /** The dictation log is OFF until the owner turns it on. */
    fun logOn(c: Context): Boolean = prefs(c).getBoolean("dictation_log", false)
    fun setLogOn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("dictation_log", on).apply()

    fun language(c: Context): String =
        prefs(c).getString("language", "en").takeIf { v -> LANGUAGES.any { it.second == v } } ?: "en"
    fun setLanguage(c: Context, v: String) = prefs(c).edit().putString("language", v).apply()

    // Words and corrections are kept as the plain text you typed.
    fun wordsText(c: Context): String = prefs(c).getString("words", "") ?: ""
    fun setWordsText(c: Context, v: String) = prefs(c).edit().putString("words", v).apply()
    fun correctionsText(c: Context): String = prefs(c).getString("corrections", "") ?: ""
    fun setCorrectionsText(c: Context, v: String) = prefs(c).edit().putString("corrections", v).apply()

    fun words(c: Context): List<String> =
        wordsText(c).split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Lines like "Zack -> Zach" (also "=" or "→") become (heard, write) pairs. */
    fun corrections(c: Context): List<Pair<String, String>> =
        correctionsText(c).lines().mapNotNull { line ->
            val m = Regex("^(.*?)\\s*(?:->|→|=)\\s*(.*)$").find(line.trim()) ?: return@mapNotNull null
            val heard = m.groupValues[1].trim()
            val write = m.groupValues[2].trim()
            // Only an exact match is "nothing to fix": a change of capitals (iphone -> iPhone) is a real correction.
            if (heard.isEmpty() || write.isEmpty() || heard == write) null else heard to write
        }.distinctBy { it.first.lowercase() }

    /** Spellings Claude should prefer: your words plus the "write" side of each correction. */
    fun vocabulary(c: Context): List<String> =
        (words(c) + corrections(c).map { it.second }).distinct()

    /** Plain find-and-replace (not AI): whole words only, ignoring capitals, longest first. */
    fun applyCorrections(text: String, rows: List<Pair<String, String>>): String {
        var out = text
        for ((heard, write) in rows.sortedByDescending { it.first.length }) {
            val pattern = Regex("(?<![\\p{L}\\p{N}_])" + Regex.escape(heard) + "(?![\\p{L}\\p{N}_])",
                RegexOption.IGNORE_CASE)
            out = pattern.replace(out, Regex.escapeReplacement(write))
        }
        return out
    }
}
