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

/**
 * Accuracy test: read five sentences aloud. For each one the app shows what Whisper heard,
 * what came out after cleanup, and a score for each. "Copy results" puts a report on the
 * clipboard so it can be pasted into the chat.
 */
class TestActivity : Activity() {

    /** [spoken] is what you read out loud. [ideal] is what a perfect cleanup should give. */
    private data class Prompt(val title: String, val spoken: String, val ideal: String, val part: Int = 1)
    private val partNames = mapOf(1 to "The basics", 2 to "Messy talking")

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
            "Yeah, so basically what I'm trying to say is we need to move faster on this.", 2)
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

    private fun rawScore(i: Int) = results[i]?.takeIf { it.text != null }?.let { Scoring.score(prompts[i].spoken, it.raw) }
    private fun cleanScore(i: Int) = results[i]?.takeIf { it.text != null }?.let { Scoring.score(prompts[i].ideal, it.text!!) }

    private fun render(i: Int) {
        val o = results[i] ?: return
        chipRows[i].removeAllViews()
        if (o.text == null) { say(i, "No result: ${o.note}"); return }
        chipRows[i].addView(scoreChip("Whisper", rawScore(i)))
        chipRows[i].addView(scoreChip("Cleaned", cleanScore(i)))
        chipRows[i].addView(scoreChip("${seconds(o.totalSeconds)} s", null))
        say(i, "Whisper heard: ${o.raw}\nAfter cleanup: ${o.text}")
    }

    /** One line per part: the average Whisper score and after-cleanup score for the sentences done so far. */
    private fun averages(): String =
        prompts.map { it.part }.distinct().mapNotNull { part ->
            val all = prompts.indices.filter { prompts[it].part == part }
            val done = all.filter { rawScore(it) != null }
            if (done.isEmpty()) null else
                "Part $part (${partNames[part]}): Whisper ${done.mapNotNull { rawScore(it) }.average().toInt()}%, " +
                "after cleanup ${done.mapNotNull { cleanScore(it) }.average().toInt()}%  (${done.size} of ${all.size} done)"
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
        averages().takeIf { it.isNotEmpty() }?.let { sb.append(it).append("\n") }
        for (i in done) {
            val o = results[i]!!
            sb.append("\n--- ${i + 1}. ${prompts[i].title} ---\n")
            sb.append("Read:     ${prompts[i].spoken}\n")
            sb.append("Ideal:    ${prompts[i].ideal}\n")
            if (o.text == null) { sb.append("Result:   none (${o.note})\n"); continue }
            sb.append("Whisper:  ${o.raw}\n")
            sb.append("Cleaned:  ${o.text}\n")
            sb.append("Scores:   Whisper ${rawScore(i)}%, cleaned ${cleanScore(i)}%, ${seconds(o.totalSeconds)} s, loudest ${"%.3f".format(o.loudest)}\n")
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
