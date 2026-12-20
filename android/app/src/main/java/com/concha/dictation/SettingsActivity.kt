package com.concha.dictation

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Settings (look saved in design/mockups/02, 04): speech model, Claude key, language, microphone,
 * email mode, dictation log, your words, corrections and Teach-a-word. Nothing is kept until you tap Save,
 * except words added with Teach-a-word, which are saved at once so they are not lost.
 */
class SettingsActivity : Activity() {

    private val orange = Ui.orange
    private val muted = Ui.muted
    private val d = { v: Int -> Ui.dp(this, v) }

    // (name, size shown). ".en" means English only.
    private val modelNames = listOf("base", "base.en", "small", "small.en")
    private val modelTiles = LinkedHashMap<String, LinearLayout>()
    private lateinit var modelStatus: TextView
    private var chosenModel = "base"
    @Volatile private var downloading = false

    private lateinit var keyField: EditText
    private lateinit var keyChip: TextView
    private var keyShown = false
    private lateinit var languageSpinner: Spinner
    private val micOptions = LinkedHashMap<String, TextView>()
    private var chosenMic = "standard"
    private lateinit var emailSwitch: Switch
    private lateinit var logSwitch: Switch
    private lateinit var tightenSwitch: Switch
    private lateinit var dropPeriodSwitch: Switch
    private val periodSwitches = mutableMapOf<String, Switch>()

    // My words (chips) and Corrections (rows)
    private val words = ArrayList<String>()
    private lateinit var wordsFlow: FlowLayout
    private lateinit var correctionRows: LinearLayout

    // Teach a word
    private val dictator by lazy { Dictator(this) }
    private lateinit var teachButton: Button
    private lateinit var teachStatus: TextView
    private lateinit var heardLine: TextView
    private lateinit var writeField: EditText
    private var teachState = 0            // 0 = idle, 1 = recording, 2 = working
    private var lastHeard = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.bg
        window.navigationBarColor = Ui.bg
        chosenModel = Settings.model(this)
        chosenMic = Settings.micSource(this)
        words.addAll(Settings.words(this))

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(12), d(20), d(20))
        }

        // --- Speech model ---
        val modelCard = Ui.card(this)
        modelCard.addView(Ui.title(this, "Speech model"))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(12), 0, 0) }
        for (pair in modelNames.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (name in pair) {
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(14), d(12), d(14), d(12))
                    setOnClickListener { chooseModel(name) }
                }
                modelTiles[name] = tile
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(d(4), d(4), d(4), d(4)) })
            }
            grid.addView(row)
        }
        modelCard.addView(grid)
        modelStatus = Ui.body(this, "Bigger models are more accurate but slower.", 13f).apply { setPadding(0, d(8), 0, 0) }
        modelCard.addView(modelStatus)
        column.addView(modelCard)

        // --- Claude key ---
        val hasKey = dictator.savedKey().isNotEmpty()
        val keyCard = Ui.card(this)
        keyChip = Ui.chip(this, "Key saved").apply {
            setTextColor(Ui.green); background = Ui.shape(this@SettingsActivity, Color.parseColor("#17301F"), 10)
            visibility = if (hasKey) View.VISIBLE else View.GONE
            (layoutParams as LinearLayout.LayoutParams).leftMargin = d(10)
        }
        keyCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(Ui.title(this@SettingsActivity, "Claude key")); addView(keyChip)
        })
        keyField = field(if (hasKey) "••••••••••••••••••••" else "Paste your key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setSingleLine(true)
        }
        val showBtn = smallButton("Show") {
            keyShown = !keyShown
            keyField.transformationMethod = if (keyShown) null else PasswordTransformationMethod.getInstance()
            (it as Button).text = if (keyShown) "Hide" else "Show"
        }
        val pasteBtn = smallButton("Paste") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) { keyField.setText(text); keyField.setSelection(text.length) }
        }
        keyCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(12), 0, 0)
            addView(keyField, LinearLayout.LayoutParams(0, -2, 1f))
            addView(showBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(8) })
            addView(pasteBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(8) })
        })
        keyCard.addView(Ui.body(this, "Used only to clean up your text. Audio never leaves your phone.", 13f).apply { setPadding(0, d(10), 0, 0) })
        keyCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, d(8), 0, 0)
            addView(TextView(this@SettingsActivity).apply {
                text = "Get a key ↗"; textSize = 14f; setTextColor(Color.WHITE)
                setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.anthropic.com/settings/keys"))) }
            })
            if (hasKey) addView(TextView(this@SettingsActivity).apply {
                text = "Remove key"; textSize = 14f; setTextColor(Ui.red); setPadding(d(24), 0, 0, 0)
                setOnClickListener { confirmRemoveKey() }
            })
        })
        column.addView(keyCard)

        // --- Speech language ---
        val langCard = Ui.card(this)
        langCard.addView(Ui.title(this, "Speech language"))
        languageSpinner = Spinner(this).apply {
            adapter = object : ArrayAdapter<String>(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                Settings.LANGUAGES.map { it.first }) {
                private fun styled(v: View) = v.apply { (this as TextView).setTextColor(Color.WHITE); setBackgroundColor(Ui.card) }
                override fun getView(p: Int, c: View?, parent: ViewGroup) = styled(super.getView(p, c, parent))
                override fun getDropDownView(p: Int, c: View?, parent: ViewGroup) = styled(super.getDropDownView(p, c, parent))
            }
            setSelection(Settings.LANGUAGES.indexOfFirst { it.second == Settings.language(this@SettingsActivity) }.coerceAtLeast(0))
            background = Ui.shape(this@SettingsActivity, Ui.field, 14, Color.parseColor("#44444F"))
            setPopupBackgroundDrawable(Ui.shape(this@SettingsActivity, Ui.card, 14, Ui.border))
        }
        langCard.addView(languageSpinner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(12) })
        langCard.addView(Ui.body(this, "English-only models always use English.", 13f).apply { setPadding(0, d(8), 0, 0) })
        column.addView(langCard)

        // --- Microphone (three options in one bar) ---
        val micCard = Ui.card(this)
        micCard.addView(Ui.title(this, "Microphone"))
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(d(4), d(4), d(4), d(4))
            background = Ui.shape(this@SettingsActivity, Ui.field, 14)
        }
        for ((key, text) in Settings.MIC_SOURCES) {
            val opt = TextView(this).apply {
                this.text = text; textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setPadding(d(4), d(10), d(4), d(10)); setOnClickListener { chosenMic = key; refreshMic() }
            }
            micOptions[key] = opt
            bar.addView(opt, LinearLayout.LayoutParams(0, -2, 1f))
        }
        micCard.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(12) })
        column.addView(micCard)

        // --- Email mode ---
        emailSwitch = Ui.switch(this, Settings.emailMode(this))
        column.addView(switchCard("Email mode", emailSwitch,
            "Lays out your words as an email in Gmail, Outlook and other email apps. Only the app's name is sent, never your screen. It never adds words you didn't say."))

        // --- Texting: no final period ---
        dropPeriodSwitch = Ui.switch(this, Settings.dropPeriod(this))
        val textingCard = switchCard("Texting: no final period", dropPeriodSwitch,
            "A period at the very end of a text can read as cold, so Concha leaves it off in these apps. ? and ! stay, and so do periods inside the message. Say \"period\" last and it stays.")
        for (app in TextingApps.all) {
            val sw = Ui.switch(this, app.id !in Settings.periodOff(this))
            periodSwitches[app.id] = sw
            textingCard.addView(Ui.row(this, Ui.body(this, app.name, 15f, Color.WHITE), sw).apply { setPadding(0, d(14), 0, 0) })
        }
        column.addView(textingCard)

        // --- Tighten up sentences ---
        tightenSwitch = Ui.switch(this, Settings.tighten(this))
        column.addView(switchCard("Tighten up sentences", tightenSwitch,
            "Shortens wordy, repeating sentences so they get to the point. It keeps every fact, name, number and request. Off by default. The Dictation log shows what you said next to what was typed."))

        // --- Dictation log ---
        logSwitch = Ui.switch(this, Settings.logOn(this))
        column.addView(switchCard("Dictation log", logSwitch,
            "Saves a list of your dictations on this phone only. Text only, never audio. Entries older than 14 days are deleted."))

        // --- My words ---
        val wordsCard = Ui.card(this)
        wordsCard.addView(Ui.title(this, "My words"))
        wordsFlow = FlowLayout(this, d(8)).apply { setPadding(0, d(12), 0, 0) }
        wordsCard.addView(wordsFlow)
        wordsCard.addView(Ui.body(this, "Names and terms spelled your way.", 13f).apply { setPadding(0, d(10), 0, 0) })
        column.addView(wordsCard)
        refreshWords()

        // --- Corrections ---
        val corrCard = Ui.card(this)
        corrCard.addView(Ui.title(this, "Corrections"))
        corrCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, d(12), 0, d(4))
            addView(Ui.body(this@SettingsActivity, "When Concha hears", 13f), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(this@SettingsActivity), LinearLayout.LayoutParams(d(30), 1))
            addView(Ui.body(this@SettingsActivity, "Write", 13f), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(this@SettingsActivity), LinearLayout.LayoutParams(d(36), 1))
        })
        correctionRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        corrCard.addView(correctionRows)
        for ((heard, write) in Settings.corrections(this)) addCorrectionRow(heard, write)
        corrCard.addView(Ui.outlineButton(this, "+  Add correction").apply { setOnClickListener { addCorrectionRow("", "").first.requestFocus() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(8) })
        corrCard.addView(Ui.body(this, "Swaps the left word for the right word, every time.", 13f).apply { setPadding(0, d(10), 0, 0) })
        column.addView(corrCard)

        // --- Teach Concha a word ---
        val teachCard = Ui.card(this)
        teachCard.addView(Ui.title(this, "Teach Concha a word"))
        teachButton = Ui.outlineButton(this, "●  Record", 16f).apply {
            background = Ui.shape(this@SettingsActivity, Color.TRANSPARENT, 24, orange, 2)
            setTextColor(orange); setOnClickListener { onTeachButton() }
        }
        teachCard.addView(teachButton, LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(12) })
        teachStatus = Ui.body(this, "Say the word or name the way you normally do.", 13f).apply { setPadding(0, d(10), 0, 0) }
        teachCard.addView(teachStatus)
        heardLine = Ui.body(this, "", 16f, Color.WHITE).apply { setPadding(0, d(6), 0, 0); visibility = View.GONE }
        teachCard.addView(heardLine)
        writeField = field("How should it be written?").apply { setSingleLine(true) }
        teachCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(12), 0, 0)
            addView(writeField, LinearLayout.LayoutParams(0, -2, 1f))
            addView(smallButton("Add") { addTaught() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(8) })
        })
        column.addView(teachCard)

        // --- Page: top bar, scrolling cards, pinned Save ---
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bg) }
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(d(20), d(24), d(20), d(8))
            addView(Ui.icon(this@SettingsActivity, R.drawable.ic_back, Color.WHITE, 26).apply {
                setPadding(d(4), d(4), d(4), d(4)); setOnClickListener { finish() }
            })
            addView(TextView(this@SettingsActivity).apply {
                text = "Settings"; textSize = 28f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                setPadding(d(14), 0, 0, 0)
            })
        })
        page.addView(ScrollView(this).apply { addView(column) }, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(Ui.primaryButton(this, "Save").apply { setOnClickListener { save() } },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(20), d(8), d(20), d(16)) })
        setContentView(page)
        refreshModelTiles()
        refreshMic()
    }

    // ----- small building blocks -----

    /** A card with a title and a switch on one line, and a short explanation under it. */
    private fun switchCard(title: String, sw: Switch, explanation: String): LinearLayout = Ui.card(this).apply {
        addView(Ui.row(this@SettingsActivity, Ui.title(this@SettingsActivity, title), sw))
        addView(Ui.body(this@SettingsActivity, explanation, 13f).apply { setPadding(0, d(8), 0, 0) })
    }

    /** A dark rounded text box with a thin outline. */
    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#6A6A74")); textSize = 16f
        background = Ui.shape(this@SettingsActivity, Ui.field, 14, Color.parseColor("#44444F"))
        setPadding(d(14), d(12), d(14), d(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun smallButton(text: String, onClick: (View) -> Unit) = Ui.outlineButton(this, text, 14f).apply {
        setOnClickListener { onClick(it) }
    }

    // ----- Speech model -----

    private fun sizeOf(name: String) = if (name.startsWith("small")) "640 MB" else "210 MB"

    private fun refreshModelTiles() {
        for ((name, tile) in modelTiles) {
            val downloaded = SpeechModel.named(this, name).isDownloaded()
            val selected = chosenModel == name
            tile.background = Ui.shape(this, Ui.field, 14, if (selected) orange else Color.parseColor("#44444F"), if (selected) 2 else 1)
            tile.removeAllViews()
            tile.addView(Ui.title(this, name, 17f))
            tile.addView(Ui.body(this, sizeOf(name) + "   " + (if (downloaded) "Downloaded ✓" else "Download ↓"), 12f).apply {
                setPadding(0, d(4), 0, 0)
                if (downloaded) setTextColor(Color.parseColor("#7FC794"))
            })
        }
    }

    private fun chooseModel(name: String) {
        if (downloading || name == chosenModel) return
        if (SpeechModel.named(this, name).isDownloaded()) { chosenModel = name; refreshModelTiles(); return }
        AlertDialog.Builder(this)
            .setTitle("Download the $name model?")
            .setMessage("It's about ${sizeOf(name)}. Use Wi-Fi if you can, and keep this screen open until it finishes.")
            .setPositiveButton("Download") { _, _ -> download(name) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun download(name: String) {
        downloading = true
        modelTiles.values.forEach { it.isEnabled = false }
        modelStatus.text = "Downloading $name: 0%  (keep this screen open)"
        thread {
            try {
                SpeechModel.named(this, name).download { pct ->
                    runOnUiThread { modelStatus.text = "Downloading $name: $pct%  (keep this screen open)" }
                }
                runOnUiThread { chosenModel = name; Toast.makeText(this, "Downloaded. Press Save to use it.", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                runOnUiThread { modelStatus.text = "Download failed: ${e.message}" }
            } finally {
                downloading = false
                runOnUiThread {
                    modelTiles.values.forEach { it.isEnabled = true }
                    refreshModelTiles()
                    if (!modelStatus.text.startsWith("Download failed")) modelStatus.text = "Bigger models are more accurate but slower."
                }
            }
        }
    }

    // ----- Microphone -----

    private fun refreshMic() {
        for ((key, v) in micOptions)
            v.background = if (chosenMic == key) Ui.shape(this, Color.parseColor("#3A3A44"), 11) else null
    }

    // ----- Claude key -----

    private fun confirmRemoveKey() {
        AlertDialog.Builder(this).setTitle("Remove your Claude key?")
            .setMessage("Concha will type what you said but cannot clean it up until you add a key again.")
            .setPositiveButton("Remove") { _, _ ->
                getSharedPreferences("concha", MODE_PRIVATE).edit().remove("claude_key").apply()
                keyChip.visibility = View.GONE
                keyField.hint = "Paste your key"
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ----- My words -----

    private fun refreshWords() {
        wordsFlow.removeAllViews()
        for (w in words.toList()) wordsFlow.addView(Ui.chip(this, "$w   ✕").apply {
            textSize = 15f; setTextColor(Color.WHITE)
            background = Ui.shape(this@SettingsActivity, Ui.field, 14, Color.parseColor("#44444F"))
            setPadding(d(14), d(8), d(14), d(8))
            (layoutParams as? LinearLayout.LayoutParams)?.setMargins(0, 0, 0, 0)
            setOnClickListener { words.remove(w); refreshWords() }
        })
        wordsFlow.addView(Ui.chip(this, "+  Add word").apply {
            textSize = 15f; setTextColor(Color.WHITE)
            background = Ui.shape(this@SettingsActivity, Ui.chip, 14, Color.parseColor("#44444F"))
            setPadding(d(14), d(8), d(14), d(8))
            setOnClickListener { askForWord() }
        })
    }

    private fun askForWord() {
        val input = field("A name or term").apply { setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Add a word").setView(input)
            .setPositiveButton("Add") { _, _ ->
                val w = input.text.toString().trim()
                if (w.isNotEmpty() && words.none { it.equals(w, ignoreCase = true) }) { words.add(w); refreshWords() }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ----- Corrections -----

    /** Adds one "heard -> write" row. Returns its two text boxes. */
    private fun addCorrectionRow(heard: String, write: String): Pair<EditText, EditText> {
        val left = field("heard").apply { setText(heard); setSingleLine(true) }
        val right = field("write").apply { setText(write); setSingleLine(true) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(4), 0, d(4))
        }
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Ui.icon(this, R.drawable.ic_arrow, muted, 18).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(d(6), 0, d(6), 0) })
        row.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Ui.icon(this, R.drawable.ic_close, muted, 20).apply {
            (layoutParams as LinearLayout.LayoutParams).leftMargin = d(10)
            setPadding(d(2), d(2), d(2), d(2))
            setOnClickListener { correctionRows.removeView(row) }
        })
        correctionRows.addView(row)
        return left to right
    }

    /** The rows as saved text: one "heard -> write" per line (blank rows skipped). */
    private fun correctionsAsText(): String {
        val lines = ArrayList<String>()
        for (i in 0 until correctionRows.childCount) {
            val row = correctionRows.getChildAt(i) as LinearLayout
            val heard = (row.getChildAt(0) as EditText).text.toString().trim()
            val write = (row.getChildAt(2) as EditText).text.toString().trim()
            if (heard.isNotEmpty() && write.isNotEmpty()) lines.add("$heard -> $write")
        }
        return lines.joinToString("\n")
    }

    // ----- Teach a word -----

    private fun onTeachButton() {
        when (teachState) {
            1 -> {                                            // Stop and see what Whisper heard
                teachState = 2
                teachButton.text = "Working..."; teachButton.isEnabled = false
                teachStatus.text = "Listening back..."
                dictator.stopRawOnly { heard, note ->
                    runOnUiThread {
                        teachState = 0
                        teachButton.text = "●  Record"; teachButton.isEnabled = true
                        if (heard == null) {
                            teachStatus.text = note
                        } else {
                            lastHeard = heard
                            heardLine.text = "Whisper heard: $heard"; heardLine.visibility = View.VISIBLE
                            teachStatus.text = "Now type how it should be written, then tap Add."
                            writeField.requestFocus()
                        }
                    }
                }
            }
            0 -> {
                if (downloading) { teachStatus.text = "Wait for the download to finish first."; return }
                if (!SpeechModel.get(this).isDownloaded()) {
                    teachStatus.text = "The saved speech model isn't downloaded yet. Save your model choice first."; return
                }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3); return
                }
                val problem = dictator.start()
                if (problem != null) { teachStatus.text = problem; return }
                teachState = 1
                teachButton.text = "■  Stop"
                teachStatus.text = "Listening... say the word, then tap Stop."
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        teachStatus.text = if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            "Microphone allowed. Tap Record again." else "Concha needs the microphone to hear you."
    }

    private fun addTaught() {
        val heard = lastHeard.trim()
        val write = writeField.text.toString().trim()
        if (heard.isEmpty() || write.isEmpty()) { Toast.makeText(this, "Record a word and type how to write it first.", Toast.LENGTH_SHORT).show(); return }
        if (heard == write) { Toast.makeText(this, "Those are the same, nothing to fix.", Toast.LENGTH_SHORT).show(); return }
        addCorrectionRow(heard, write)
        Settings.setCorrectionsText(this, correctionsAsText())      // saved right away, so it is not lost
        lastHeard = ""; heardLine.visibility = View.GONE; writeField.setText("")
        teachStatus.text = "Added: $heard -> $write (see Corrections above)"
    }

    override fun onDestroy() {
        if (dictator.isRecording) dictator.stopRawOnly { _, _ -> }
        super.onDestroy()
    }

    // ----- Save -----

    private fun save() {
        if (downloading) { Toast.makeText(this, "Wait for the download to finish.", Toast.LENGTH_SHORT).show(); return }
        val newKey = keyField.text.toString().trim()
        if (newKey.isNotEmpty()) getSharedPreferences("concha", MODE_PRIVATE).edit().putString("claude_key", newKey).apply()
        Settings.setModel(this, chosenModel)
        Settings.setMicSource(this, chosenMic)
        Settings.setEmailMode(this, emailSwitch.isChecked)
        Settings.setLogOn(this, logSwitch.isChecked)
        Settings.setTighten(this, tightenSwitch.isChecked)
        Settings.setDropPeriod(this, dropPeriodSwitch.isChecked)
        Settings.setPeriodOff(this, TextingApps.all.filter { periodSwitches[it.id]?.isChecked == false }.map { it.id })
        Settings.setLanguage(this, Settings.LANGUAGES[languageSpinner.selectedItemPosition].second)
        Settings.setWordsText(this, words.joinToString("\n"))
        Settings.setCorrectionsText(this, correctionsAsText())
        // Read it straight back, so the message tells the truth about what was kept.
        val kept = Settings.corrections(this).size
        val typed = (0 until correctionRows.childCount).count { i ->
            val row = correctionRows.getChildAt(i) as LinearLayout
            (row.getChildAt(0) as EditText).text.isNotBlank() || (row.getChildAt(2) as EditText).text.isNotBlank()
        }
        val msg = if (kept == typed) "Saved. $kept correction${if (kept == 1) "" else "s"}."
                  else "Saved, but only $kept of $typed corrections were kept. Each row needs both sides, and they must differ."
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        // Stay on this screen (so you can keep adding words); the back arrow leaves.
        if (newKey.isNotEmpty()) {
            keyField.setText(""); keyField.hint = "••••••••••••••••••••"; keyChip.visibility = View.VISIBLE
        }
        currentFocus?.clearFocus()
    }
}
