package com.concha.dictation

/**
 * Texting apps, for "drop the final period": a period at the very end of a text can read as cold.
 * Plain code, not the AI, so it works the same every time. Only the front app's package name is used.
 */
object TextingApps {
    class App(val id: String, val name: String, val packages: List<String>)

    val all = listOf(
        App("messages", "Messages (Google or Samsung)",
            listOf("com.google.android.apps.messaging", "com.samsung.android.messaging")),
        App("whatsapp", "WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b")),
        App("slack", "Slack", listOf("com.Slack")),
        App("discord", "Discord", listOf("com.discord")),
        App("telegram", "Telegram", listOf("org.telegram.messenger")),
        App("signal", "Signal", listOf("org.thoughtcrime.securesms")),
        App("messenger", "Messenger", listOf("com.facebook.orca"))
    )

    /** The id of the texting app this package belongs to, or null. */
    fun idFor(packageName: String?): String? = all.firstOrNull { packageName in it.packages }?.id

    /** True if the speaker's last word was "period" or "full stop": they asked for it, so keep it. */
    fun saidPeriodAtEnd(raw: String): Boolean {
        val words = raw.lowercase().replace(Regex("[^\\w\\s]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.lastOrNull() == "period" || (words.size >= 2 && words.takeLast(2) == listOf("full", "stop"))
    }

    // Words that end in a period as part of the word: never drop that one.
    private val keepWords = setOf("etc", "vs", "mr", "mrs", "ms", "dr", "jr", "sr", "st", "inc", "ltd", "approx")

    /** Remove the single period at the very end of a message. "?", "!", "..." and periods inside stay. */
    fun dropFinalPeriod(text: String): String {
        val stripped = text.trimEnd()
        if (!stripped.endsWith(".") || stripped.endsWith("..")) return text
        val body = stripped.dropLast(1)
        val last = Regex("(\\S+)$").find(body)?.groupValues?.get(1) ?: ""
        if (last.contains('.') || last.trim('"', '\'', '(', ')').lowercase() in keepWords) return text
        return body + text.substring(stripped.length)
    }

    /** The outcome with its final period dropped, if the front app is a texting app that is switched on. */
    fun adjust(c: android.content.Context, outcome: Outcome, frontApp: String?): Outcome {
        val text = outcome.text ?: return outcome
        if (!Settings.dropPeriod(c)) return outcome
        val id = idFor(frontApp) ?: return outcome
        if (id in Settings.periodOff(c) || saidPeriodAtEnd(outcome.raw)) return outcome
        return outcome.copy(text = dropFinalPeriod(text))
    }
}
