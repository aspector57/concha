package com.concha.dictation

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Accuracy test: read five sentences aloud. For each one the app shows what Whisper heard,
 * what came out after cleanup, and a score for each. "Copy results" puts a report on the
 * clipboard so it can be pasted into the chat.
 */
class TestActivity : Activity() {

    /** [spoken] is what you read out loud. [ideal] is what a perfect cleanup should give. */
    private data class Prompt(val title: String, val spoken: String, val ideal: String, val part: Int = 1,
                              val mustHave: String = "", val mustNot: List<String> = emptyList(),
                              val checkRaw: Boolean = true, val simHeard: String = "")
    private val partNames = mapOf(1 to "The basics", 2 to "Messy talking", 3 to "Grammar and casual talk",
        4 to "Punctuation and slang")

    private val prompts = listOf(
        Prompt("Plain sentence",
            "I'll send you the report by Friday afternoon, and then we can go over the numbers together.",
            "I'll send you the report by Friday afternoon, and then we can go over the numbers together."),
        Prompt("Names",
            "Tomasz and Priya are meeting Doctor Nakamura on Tuesday at the Concha office.",
            "Tomasz and Priya are meeting Doctor Nakamura on Tuesday at the Concha office."),
        Prompt("Changing your mind",
            "Let's meet at three o'clock, actually, make that four o'clock on Thursday.",
            "Let's meet at four o'clock on Thursday."),
        Prompt("Filler words (say the ums out loud)",
            "Um, so I was thinking, uh, that we could, you know, order the pizza before the game starts.",
            "So I was thinking that we could order the pizza before the game starts."),
        Prompt("Casual question",
            "Hey, can you grab the keys before you leave? I think they're on the kitchen counter, but I'm not totally sure.",
            "Hey, can you grab the keys before you leave? I think they're on the kitchen counter, but I'm not totally sure."),
        // ---- Part 2: messy talking. The "ideal" is what a good cleanup should give. ----
        Prompt("Store, no wait, pharmacy",
            "So I'm going to the store, no wait, the pharmacy, and then I'll swing by your place around six, I mean seven.",
            "So I'm going to the pharmacy, and then I'll swing by your place around seven.", 2),
        Prompt("Left, no, right",
            "Turn left at the light, no, right at the light, and then it's the second building on the left.",
            "Turn right at the light, and then it's the second building on the left.", 2),
        Prompt("Tuesday, no, Wednesday",
            "The meeting is on Tuesday, no, Wednesday at three.",
            "The meeting is on Wednesday at three.", 2),
        Prompt("Stutters and repeats",
            "I I think we should, we should probably, um, probably call them back before before lunch.",
            "I think we should probably call them back before lunch.", 2),
        Prompt("A list that should stay as is",
            "We could meet Tuesday or Wednesday, whichever works for you.",
            "We could meet Tuesday or Wednesday, whichever works for you.", 2),
        Prompt("Filler: like",
            "Yeah so basically what I'm trying to say is, like, we need to move faster on this.",
            "Yeah, so basically what I'm trying to say is we need to move faster on this.", 2),
        // ---- Part 3: grammar. Read the mistakes exactly as written. Fixes expected; casual speech should stay. ----
        Prompt("Grammar: they was (fix)",
            "They was late for the meeting because the train was delayed.",
            "They were late for the meeting because the train was delayed.", 3),
        Prompt("Grammar: me and him (fix)",
            "Me and him went to the store after work.",
            "He and I went to the store after work.", 3),
        Prompt("Grammar: I seen (fix)",
            "I seen him at the office yesterday.",
            "I saw him at the office yesterday.", 3),
        Prompt("Casual: gonna, wanna (should stay)",
            "I'm gonna grab lunch, you wanna come?",
            "I'm gonna grab lunch, you wanna come?", 3),
        Prompt("Short reply: me too (should stay)",
            "Me too, I'm so tired of this rain.",
            "Me too, I'm so tired of this rain.", 3),
        Prompt("Slang: ain't (should stay)",
            "That ain't gonna work, man.",
            "That ain't gonna work, man.", 3),
        // ---- Part 4: say the punctuation names out loud. The "Symbols" chip checks the final text; the
        // Whisper score is hidden here because Whisper may write the symbol itself. ----
        Prompt("Say: exclamation mark",
            "That was so funny, exclamation mark.",
            "That was so funny!", 4, mustHave = "!", mustNot = listOf(".!", " !", "exclamation"), checkRaw = false, simHeard = "That was so funny. Exclamation mark."),
        Prompt("Say: question mark",
            "Are you coming tonight, question mark.",
            "Are you coming tonight?", 4, mustHave = "?", mustNot = listOf("?.", " ?", "question mark"), checkRaw = false, simHeard = "Are you coming tonight? Question mark."),
        Prompt("Say: new line, new paragraph",
            "Hey Sarah, new line, thanks for the update, new paragraph, see you Monday.",
            "Hey Sarah thanks for the update see you Monday", 4, mustHave = "\n",
            mustNot = listOf("new line", "new paragraph"), checkRaw = false, simHeard = "Hey Sarah. New line. Thanks for the update. New paragraph. See you Monday."),
        Prompt("Slang: lol (should stay)",
            "That was hilarious, lol, I can't believe he did that.",
            "That was hilarious, lol, I can't believe he did that.", 4, mustHave = "lol", mustNot = listOf("hello")),
        Prompt("Slang: omg, btw (should stay)",
            "Omg, btw I'll be about ten minutes late.",
            "Omg, btw I'll be about ten minutes late.", 4, mustHave = "btw"),
        Prompt("Talking about punctuation (should stay)",
            "What does an exclamation mark mean in math?",
            "What does an exclamation mark mean in math?", 4, mustHave = "exclamation mark")
    )

    private val orange = Ui.orange
    private val d = { v: Int -> Ui.dp(this, v) }
    private val dictator by lazy { Dictator(this) }
    private val results = arrayOfNulls<Outcome>(prompts.size)
    private val chipRows = ArrayList<LinearLayout>()
    private val detailViews = ArrayList<TextView>()
    private val buttons = ArrayList<Button>()
    private val playButtons = ArrayList<Button>()
    private var track: AudioTrack? = null
    private var active = -1                      // which sentence is being recorded or worked on
    private lateinit var summary: TextView
    private lateinit var simButton: Button
    @Volatile private var simulating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.bg
        window.navigationBarColor = Ui.bg
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(20), d(4), d(20), d(20))
        }
        column.addView(Ui.body(this, "Read each sentence out loud, then stop. Concha scores it.", 15f))
        column.addView(Ui.body(this, "Model: ${Settings.model(this)}, microphone: ${Settings.micSource(this)}. Say the ums too. " +
            "Change the model in Settings to test another one.", 13f).apply { setPadding(0, d(6), 0, 0) })
        simButton = Ui.outlineButton(this, "Run simulation (no talking)", 15f).apply { setOnClickListener { simulate() } }
        column.addView(simButton, LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(12) })
        column.addView(Ui.body(this, "The simulation types each sentence in as if Whisper had heard it, then runs the real cleanup " +
            "and scores it. It tests the cleanup only (no microphone, so no Whisper score). Costs a few cents.", 12f).apply { setPadding(0, d(6), 0, 0) })
        summary = Ui.body(this, "", 14f, Color.WHITE).apply {
            setTypeface(null, Typeface.BOLD); setPadding(0, d(14), 0, 0); visibility = View.GONE
        }
        column.addView(summary)

        prompts.forEachIndexed { i, p ->
            if (i == 0 || p.part != prompts[i - 1].part)
                column.addView(Ui.title(this, "Part ${p.part}: ${partNames[p.part]}", 20f).apply { setPadding(0, d(24), 0, d(10)) })
            val card = Ui.card(this)
            card.addView(Ui.body(this, "${i + 1}. ${p.title}", 13f, orange).apply { setTypeface(null, Typeface.BOLD) })
            card.addView(Ui.body(this, p.spoken, 19f, Color.WHITE).apply { setPadding(0, d(8), 0, 0); setTypeface(null, Typeface.BOLD) })
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(12), 0, 0) }
            chipRows.add(chips); card.addView(chips)
            val detail = Ui.body(this, "", 13f, Color.parseColor("#B5B5BE")).apply { setPadding(0, d(10), 0, 0); visibility = View.GONE }
            detailViews.add(detail); card.addView(detail)

            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(14), 0, 0) }
            val rec = Button(this).apply {
                text = "Record"; textSize = 16f; isAllCaps = false; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
                background = Ui.shape(this@TestActivity, orange, 22); stateListAnimator = null
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(d(22), d(11), d(22), d(11)); setOnClickListener { onRecord(i) }
            }
            buttons.add(rec); row.addView(rec)
            val play = Ui.outlineButton(this, "▶  Play back", 15f).apply {
                visibility = View.GONE; setOnClickListener { results[i]?.audio?.let { play(it) } }
            }
            playButtons.add(play)
            row.addView(play, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(10) })
            card.addView(row)
            column.addView(card)
        }

        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bg) }
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(d(20), d(24), d(20), d(12))
            addView(Ui.icon(this@TestActivity, R.drawable.ic_back, Color.WHITE, 26).apply {
                setPadding(d(4), d(4), d(4), d(4)); setOnClickListener { finish() }
            })
            addView(TextView(this@TestActivity).apply {
                text = "Accuracy test"; textSize = 28f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                setPadding(d(14), 0, 0, 0)
            })
        })
        page.addView(ScrollView(this).apply { addView(column) }, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(Ui.primaryButton(this, "Copy results").apply { setOnClickListener { copyReport() } },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(20), d(8), d(20), d(16)) })
        setContentView(page)
    }

    /** A small score chip: green for 90 and up, amber for 75 and up, red below that. */
    private fun scoreChip(label: String, pct: Int?): TextView {
        val (fg, bg) = when {
            pct == null -> Color.parseColor("#B5B5BE") to Ui.chip
            pct >= 90 -> Color.parseColor("#34C759") to Color.parseColor("#17301F")
            pct >= 75 -> Color.parseColor("#E0A93B") to Color.parseColor("#33280F")
            else -> Color.parseColor("#F06A6A") to Color.parseColor("#3A1B1B")
        }
        return Ui.chip(this, if (pct == null) label else "$label $pct%").apply {
            setTextColor(fg); background = Ui.shape(this@TestActivity, bg, 12); textSize = 14f
        }
    }

    /** Runs every sentence through the real cleanup without the microphone, as if Whisper had heard it. */
    private fun simulate() {
        if (active != -1 || simulating) return
        val key = getSharedPreferences("concha", MODE_PRIVATE).getString("claude_key", "") ?: ""
        if (key.isEmpty()) { summary.text = "Add your Claude key first (Settings > Claude key)."; summary.visibility = View.VISIBLE; return }
        simulating = true
        simButton.isEnabled = false; buttons.forEach { it.isEnabled = false }
        thread {
            for ((i, p) in prompts.withIndex()) {
                runOnUiThread { summary.text = "Simulating ${i + 1} of ${prompts.size}..."; summary.visibility = View.VISIBLE }
                val heard = p.simHeard.ifEmpty { p.spoken }
                val started = System.currentTimeMillis()
                val outcome = try {
                    val cleaned = Cleaner.clean(key, heard, Settings.vocabulary(this))
                    Outcome(Settings.applyCorrections(cleaned, Settings.corrections(this)), "", true, 0.0,
                        (System.currentTimeMillis() - started) / 1000.0, "simulated", heard)
                } catch (e: Exception) {
                    Outcome(null, "Cleanup failed: ${e.message}", false, 0.0, 0.0, "simulated", heard)
                }
                results[i] = outcome
                runOnUiThread { playButtons[i].visibility = View.GONE; render(i) }
            }
            runOnUiThread {
                simulating = false; simButton.isEnabled = true; buttons.forEach { it.isEnabled = true }
                updateSummary()
            }
        }
    }

    private fun say(i: Int, message: String) {
        detailViews[i].text = message
        detailViews[i].visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun onRecord(i: Int) {
        if (active == i && dictator.isRecording) {              // Stop
            buttons[i].text = "Working..."; buttons[i].isEnabled = false
            say(i, "Writing it out...")
            dictator.stop { outcome -> runOnUiThread { finished(i, outcome) } }
            return
        }
        if (active != -1) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        val problem = dictator.start()
        if (problem != null) { say(i, problem); return }
        active = i
        buttons.forEachIndexed { n, b -> if (n != i) b.isEnabled = false }
        buttons[i].text = "Stop"
        chipRows[i].removeAllViews()
        say(i, "Listening...")
    }

    private fun finished(i: Int, o: Outcome) {
        results[i] = o
        active = -1
        buttons.forEach { it.isEnabled = true; it.text = "Record" }
        buttons[i].text = "Record again"
        playButtons[i].visibility = if (o.audio != null) View.VISIBLE else View.GONE
        render(i)
        updateSummary()
    }

    // ----- scoring -----

    /** Plays the recording through the speaker so you can hear exactly what Whisper got. It stays on the phone. */
    private fun play(samples: FloatArray) {
        track?.release()
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(samples.size * 4)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        t.play()
        track = t
    }

    /** A number like 2.3, formatted on its own (never mixed into text that contains a percent sign). */
    private fun seconds(x: Double) = "%.1f".format(x)

    private fun rawScore(i: Int) = results[i]?.takeIf { it.text != null && prompts[i].checkRaw && it.model != "simulated" }?.let { Scoring.score(prompts[i].spoken, it.raw) }

    /** For the punctuation and slang prompts: the final text has the symbol/word it should, and no stray bits. Null if not checked. */
    private fun symbolsOk(i: Int): Boolean? {
        val p = prompts[i]; val text = results[i]?.text ?: return null
        if (p.mustHave.isEmpty() && p.mustNot.isEmpty()) return null
        return (p.mustHave.isEmpty() || text.contains(p.mustHave, ignoreCase = true)) &&
            p.mustNot.none { text.contains(it, ignoreCase = true) }
    }
    private fun cleanScore(i: Int) = results[i]?.takeIf { it.text != null }?.let { Scoring.score(prompts[i].ideal, it.text!!) }

    private fun render(i: Int) {
        val o = results[i] ?: return
        chipRows[i].removeAllViews()
        if (o.text == null) { say(i, "No result: ${o.note}"); return }
        if (rawScore(i) != null) chipRows[i].addView(scoreChip("Whisper", rawScore(i)))
        chipRows[i].addView(scoreChip("Cleaned", cleanScore(i)))
        symbolsOk(i)?.let { good ->
            chipRows[i].addView(Ui.chip(this, if (good) "Symbols OK" else "Symbols wrong").apply {
                setTextColor(if (good) Color.parseColor("#34C759") else Color.parseColor("#F06A6A")); textSize = 14f
                background = Ui.shape(this@TestActivity, if (good) Color.parseColor("#17301F") else Color.parseColor("#3A1B1B"), 12)
            })
        }
        chipRows[i].addView(scoreChip("${seconds(o.totalSeconds)} s", null))
        say(i, (if (o.model == "simulated") "Simulated Whisper text: " else "Whisper heard: ") + "${o.raw}\nAfter cleanup: ${o.text}")
    }

    /** One line per part: average scores for the sentences done so far (Whisper only where that score applies). */
    private fun averages(): String =
        prompts.map { it.part }.distinct().mapNotNull { part ->
            val all = prompts.indices.filter { prompts[it].part == part }
            val done = all.filter { cleanScore(it) != null }
            if (done.isEmpty()) null else {
                val raw = done.mapNotNull { rawScore(it) }
                val sym = done.mapNotNull { symbolsOk(it) }
                "Part $part (${partNames[part]}): " +
                    (if (raw.isEmpty()) "" else "Whisper ${raw.average().toInt()}%, ") +
                    "after cleanup ${done.mapNotNull { cleanScore(it) }.average().toInt()}%" +
                    (if (sym.isEmpty()) "" else ", symbols ${sym.count { it }} of ${sym.size} right") +
                    "  (${done.size} of ${all.size} done)"
            }
        }.joinToString("\n")

    private fun updateSummary() {
        summary.text = averages()
        summary.visibility = if (summary.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun copyReport() {
        val done = prompts.indices.filter { results[it] != null }
        if (done.isEmpty()) { Toast.makeText(this, "Record at least one sentence first.", Toast.LENGTH_SHORT).show(); return }
        val sb = StringBuilder()
        sb.append("CONCHA ACCURACY TEST\n")
        sb.append("Model: ${Settings.model(this)}   Microphone: ${Settings.micSource(this)}   Language: ${Settings.language(this).ifEmpty { "auto" }}\n")
        if (results.any { it?.model == "simulated" })
            sb.append("SIMULATED results are marked below: text was typed in as if Whisper heard it, so they test cleanup only.\n")
        averages().takeIf { it.isNotEmpty() }?.let { sb.append(it).append("\n") }
        for (i in done) {
            val o = results[i]!!
            sb.append("\n--- ${i + 1}. ${prompts[i].title}${if (o.model == "simulated") "  [SIMULATED]" else ""} ---\n")
            sb.append("Read:     ${prompts[i].spoken}\n")
            sb.append("Ideal:    ${prompts[i].ideal}\n")
            if (o.text == null) { sb.append("Result:   none (${o.note})\n"); continue }
            sb.append("Whisper:  ${o.raw}\n")
            sb.append("Cleaned:  ${o.text}\n")
            sb.append("Scores:   " + (rawScore(i)?.let { "Whisper $it%, " } ?: "") + "cleaned ${cleanScore(i)}%" +
                (symbolsOk(i)?.let { ", symbols ${if (it) "OK" else "WRONG"}" } ?: "") +
                ", ${seconds(o.totalSeconds)} s, loudest ${"%.3f".format(o.loudest)}\n")
        }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Concha test", sb.toString()))
        Toast.makeText(this, "Copied. Paste it to Claude.", Toast.LENGTH_LONG).show()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED)
            Toast.makeText(this, "Concha needs the microphone to hear you.", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        track?.release()
        if (dictator.isRecording) dictator.stop { }
        super.onDestroy()
    }
}
