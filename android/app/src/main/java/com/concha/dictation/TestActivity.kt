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

    private val orange = Color.parseColor("#E8571A")
    private val muted = Color.parseColor("#9A9AA3")
    private val dictator by lazy { Dictator(this) }
    private val results = arrayOfNulls<Outcome>(prompts.size)
    private val resultViews = ArrayList<TextView>()
    private val buttons = ArrayList<Button>()
    private val playButtons = ArrayList<Button>()
    private var track: AudioTrack? = null
    private var active = -1                      // which sentence is being recorded or worked on
    private lateinit var summary: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0B"))
            setPadding(48, 72, 48, 72)
        }
        column.addView(text("Accuracy test", 28f, Color.WHITE, bold = true))
        column.addView(text("Model: ${Settings.model(this)}, microphone: ${Settings.micSource(this)}.  Tap Record, read the sentence exactly as written " +
            "(say the ums too), then tap Stop. Do as many as you like, then tap Copy results and paste it to Claude. " +
            "Change the model in Settings to test another one.", 14f, muted))
        summary = text("", 15f, Color.WHITE, bold = true).apply { setPadding(0, 24, 0, 8) }
        column.addView(summary)

        prompts.forEachIndexed { i, p ->
            if (i == 0 || p.part != prompts[i - 1].part)
                column.addView(text("Part ${p.part}: ${partNames[p.part]}", 22f, Color.WHITE, bold = true).apply { setPadding(0, 72, 0, 0) })
            column.addView(text("${i + 1}. ${p.title}", 17f, orange, bold = true).apply { setPadding(0, 48, 0, 8) })
            column.addView(text("“${p.spoken}”", 17f, Color.WHITE))
            val b = Button(this).apply {
                this.text = "Record"; setTextColor(Color.WHITE); setBackgroundColor(orange)
                setOnClickListener { onRecord(i) }
            }
            buttons.add(b)
            column.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
            val play = Button(this).apply {
                this.text = "▶ Play back what it heard"; setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2E2E34")); visibility = android.view.View.GONE
                setOnClickListener { results[i]?.audio?.let { play(it) } }
            }
            playButtons.add(play)
            column.addView(play, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 })
            val r = text("", 14f, Color.parseColor("#CFCFD6"))
            resultViews.add(r)
            column.addView(r)
        }
        column.addView(Button(this).apply {
            text = "Copy results"; textSize = 17f; setTextColor(Color.WHITE); setBackgroundColor(orange)
            setOnClickListener { copyReport() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 64 })
        column.addView(Button(this).apply {
            text = "Back"; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#2E2E34"))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0A0A0B")); addView(column) })
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, 6, 0, 6)
    }

    private fun onRecord(i: Int) {
        if (active == i && dictator.isRecording) {              // Stop
            buttons[i].text = "Working..."; buttons[i].isEnabled = false
            resultViews[i].text = "Writing it out..."
            dictator.stop { outcome -> runOnUiThread { finished(i, outcome) } }
            return
        }
        if (active != -1) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        val problem = dictator.start()
        if (problem != null) { resultViews[i].text = problem; return }
        active = i
        buttons.forEachIndexed { n, b -> if (n != i) b.isEnabled = false }
        buttons[i].text = "Stop"
        resultViews[i].text = "Listening..."
    }

    private fun finished(i: Int, o: Outcome) {
        results[i] = o
        active = -1
        buttons.forEach { it.isEnabled = true; it.text = "Record" }
        buttons[i].text = "Record again"
        playButtons[i].visibility = if (o.audio != null) android.view.View.VISIBLE else android.view.View.GONE
        render(i)
        updateSummary()
    }

    // ----- scoring -----

    private fun words(s: String) =
        s.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(' ').filter { it.isNotEmpty() }

    /** How much of [expected] was matched by [got], 0 to 100 (word by word, ignoring capitals and punctuation). */
    private fun score(expected: String, got: String): Int {
        val a = words(expected); val b = words(got)
        if (a.isEmpty()) return 0
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (x in 0..a.size) d[x][0] = x
        for (y in 0..b.size) d[0][y] = y
        for (x in 1..a.size) for (y in 1..b.size)
            d[x][y] = minOf(d[x - 1][y] + 1, d[x][y - 1] + 1, d[x - 1][y - 1] + if (a[x - 1] == b[y - 1]) 0 else 1)
        return maxOf(0, 100 - d[a.size][b.size] * 100 / a.size)
    }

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

    private fun rawScore(i: Int) = results[i]?.takeIf { it.text != null }?.let { score(prompts[i].spoken, it.raw) }
    private fun cleanScore(i: Int) = results[i]?.takeIf { it.text != null }?.let { score(prompts[i].ideal, it.text!!) }

    private fun render(i: Int) {
        val o = results[i] ?: return
        resultViews[i].text = if (o.text == null) "No result: ${o.note}" else
            "Whisper heard: ${o.raw}\n  → ${rawScore(i)}% match to what you read\n\n" +
            "After cleanup: ${o.text}\n  → ${cleanScore(i)}% match to the ideal result  (${seconds(o.totalSeconds)} s)"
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

    private fun updateSummary() { summary.text = averages() }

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
