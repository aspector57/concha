package com.concha.dictation

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Settings: which speech model to use (base is faster, small is more accurate),
 * the speech language, your personal word list, and your corrections.
 */
class SettingsActivity : Activity() {

    private val orange = Color.parseColor("#E8571A")
    private val panel = Color.parseColor("#17171A")
    private val muted = Color.parseColor("#9A9AA3")

    // (name, button text). ".en" means English only.
    private val modelChoices = listOf(
        "base" to "Base\n(fast)", "base.en" to "Base English\n(fast)",
        "small" to "Small\n(accurate)", "small.en" to "Small English\n(most accurate)"
    )
    private val modelButtons = LinkedHashMap<String, Button>()
    private lateinit var modelStatus: TextView
    private lateinit var languageSpinner: Spinner
    private lateinit var wordsField: EditText
    private lateinit var correctionsField: EditText
    private lateinit var emailBox: CheckBox
    private lateinit var logBox: CheckBox

    // Teach a word
    private val dictator by lazy { Dictator(this) }
    private lateinit var teachButton: Button
    private lateinit var teachStatus: TextView
    private lateinit var heardField: EditText
    private lateinit var writeField: EditText
    private var teachState = 0            // 0 = idle, 1 = recording, 2 = working

    private val micButtons = LinkedHashMap<String, Button>()
    private var chosenMic = "standard"
    private var chosenModel = "base"
    @Volatile private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chosenModel = Settings.model(this)
        chosenMic = Settings.micSource(this)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0B"))
            setPadding(48, 72, 48, 72)
        }
        column.addView(label("Settings", 30f, Color.WHITE, bold = true))

        // --- Speech accuracy ---
        column.addView(heading("Speech model"))
        column.addView(label("Base is faster. Small is more accurate but slower and a bigger download. The English ones only understand English but are a bit better at it. Try them and keep the one you like.", 14f, muted))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 16, 0, 8) }
        for (pair in modelChoices.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((name, text) in pair) {
                val b = modelButton(text) { chooseModel(name) }
                modelButtons[name] = b
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(6, 6, 6, 6) })
            }
            grid.addView(row)
        }
        column.addView(grid)
        modelStatus = label("", 14f, muted)
        column.addView(modelStatus)

        // --- Email mode ---
        column.addView(heading("Email mode"))
        column.addView(label("When you dictate in an email app (Gmail, Outlook, Samsung Email and a few more), Concha tells Claude the app's name so it can lay your words out as an email: greeting on its own line, paragraphs, sign-off on its own lines. It never adds words you didn't say. In other apps nothing changes. Turn this off to send no app names.", 14f, muted))
        emailBox = CheckBox(this).apply {
            text = "Use email mode"; setTextColor(Color.WHITE); isChecked = Settings.emailMode(this@SettingsActivity)
        }
        column.addView(emailBox)

        // --- Dictation log ---
        column.addView(heading("Dictation log"))
        column.addView(label("Keeps a list, on this phone only, of what you dictate with the floating logo: the time, the app, what Whisper heard and what Concha typed. Text only, never audio, and it never watches what you type yourself. Entries older than 14 days are deleted. Off until you turn it on. View it from the main screen.", 14f, muted))
        logBox = CheckBox(this).apply {
            text = "Keep a dictation log"; setTextColor(Color.WHITE); isChecked = Settings.logOn(this@SettingsActivity)
        }
        column.addView(logBox)

        // --- Microphone ---
        column.addView(heading("Microphone"))
        column.addView(label("Which microphone setting Android uses. Voice recognition is made for speech; Unprocessed is raw. If a setting is missing on your phone, Standard is used. Try each in the Accuracy test.", 14f, muted))
        val micRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 8) }
        for ((key, text) in Settings.MIC_SOURCES) {
            val b = modelButton(text) { chosenMic = key; refreshMicButtons() }
            micButtons[key] = b
            micRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(6, 6, 6, 6) })
        }
        column.addView(micRow)
        refreshMicButtons()

        // --- Language ---
        column.addView(heading("Speech language"))
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                Settings.LANGUAGES.map { it.first })
            setSelection(Settings.LANGUAGES.indexOfFirst { it.second == Settings.language(this@SettingsActivity) }.coerceAtLeast(0))
        }
        column.addView(languageSpinner)
        column.addView(label("Picking your language makes it a little quicker and more reliable. (English-only models always use English.)", 13f, muted))

        // --- Word list ---
        column.addView(heading("My words"))
        column.addView(label("Names and terms you want spelled your way. One per line.", 14f, muted))
        wordsField = box(Settings.wordsText(this), "Tomasz\nConcha")
        column.addView(wordsField)

        // --- Corrections ---
        column.addView(heading("Corrections"))
        column.addView(label("When Concha writes the left word, change it to the right one. One per line, like: Zack -> Zach", 14f, muted))
        correctionsField = box(Settings.correctionsText(this), "Zack -> Zach")
        column.addView(correctionsField)

        // --- Teach a word ---
        column.addView(heading("Teach Concha a word"))
        column.addView(label("Tap Record and say the word or name the way you normally do. Concha shows what it heard. Type how it should be written, then tap Add. It goes into Corrections above.", 14f, muted))
        teachButton = Button(this).apply {
            text = "● Record a word"; setTextColor(Color.WHITE); setBackgroundColor(orange)
            setOnClickListener { onTeachButton() }
        }
        column.addView(teachButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 })
        teachStatus = label("", 14f, muted)
        column.addView(teachStatus)
        heardField = oneLine("What it heard")
        writeField = oneLine("How it should be written")
        column.addView(heardField)
        column.addView(writeField)
        column.addView(Button(this).apply {
            text = "Add correction"; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#2E2E34"))
            setOnClickListener { addTaught() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 })

        // --- Buttons ---
        column.addView(Button(this).apply {
            text = "Save"; textSize = 17f; setTextColor(Color.WHITE); setBackgroundColor(orange)
            setOnClickListener { save() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 48 })
        column.addView(Button(this).apply {
            text = "Back"; textSize = 15f; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E2E34"))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })

        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0A0A0B")); addView(column) })
        refreshModelButtons()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, 8, 0, 8)
    }

    private fun heading(text: String) = label(text, 18f, Color.WHITE, bold = true).apply { setPadding(0, 56, 0, 8) }

    private fun modelButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 14f; setTextColor(Color.WHITE); setOnClickListener { onClick() }
    }

    private fun box(value: String, hint: String) = EditText(this).apply {
        setText(value); this.hint = hint
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#55555C"))
        setBackgroundColor(panel); setPadding(24, 24, 24, 24)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        minLines = 4; gravity = Gravity.TOP or Gravity.START
    }

    private fun oneLine(hint: String) = EditText(this).apply {
        this.hint = hint
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#55555C"))
        setBackgroundColor(panel); setPadding(24, 24, 24, 24)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(true)
    }

    private fun onTeachButton() {
        when (teachState) {
            1 -> {                                            // Stop and see what Whisper heard
                teachState = 2
                teachButton.text = "Working..."; teachButton.isEnabled = false
                teachStatus.text = "Listening back..."
                dictator.stopRawOnly { heard, note ->
                    runOnUiThread {
                        teachState = 0
                        teachButton.text = "● Record a word"; teachButton.isEnabled = true
                        if (heard == null) {
                            teachStatus.text = note
                        } else {
                            heardField.setText(heard)
                            teachStatus.text = "It heard: $heard\nNow type how it should be written, then tap Add."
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
                teachButton.text = "■ Stop"
                teachStatus.text = "Listening... say the word, then tap Stop."
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        teachStatus.text = if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            "Microphone allowed. Tap Record again." else "Concha needs the microphone to hear you."
    }

    private fun addTaught() {
        val heard = heardField.text.toString().trim()
        val write = writeField.text.toString().trim()
        if (heard.isEmpty() || write.isEmpty()) { Toast.makeText(this, "Fill in both boxes first.", Toast.LENGTH_SHORT).show(); return }
        if (heard.equals(write, ignoreCase = true)) { Toast.makeText(this, "Those are the same, nothing to fix.", Toast.LENGTH_SHORT).show(); return }
        val existing = correctionsField.text.toString().trimEnd()
        val updated = (if (existing.isEmpty()) "" else existing + "\n") + "$heard -> $write"
        correctionsField.setText(updated)
        Settings.setCorrectionsText(this, updated)         // saved right away, so it is not lost
        heardField.setText(""); writeField.setText("")
        teachStatus.text = "Added: $heard -> $write"
    }

    override fun onDestroy() {
        if (dictator.isRecording) dictator.stopRawOnly { _, _ -> }
        super.onDestroy()
    }

    private fun refreshMicButtons() {
        for ((key, b) in micButtons)
            b.setBackgroundColor(if (chosenMic == key) orange else Color.parseColor("#2E2E34"))
    }

    private fun refreshModelButtons() {
        for ((name, button) in modelButtons)
            button.setBackgroundColor(if (chosenModel == name) orange else Color.parseColor("#2E2E34"))
        if (!downloading) {
            modelStatus.text = modelChoices.joinToString("\n") { (name, _) ->
                val ok = SpeechModel.named(this, name).isDownloaded()
                "$name: " + (if (ok) "downloaded" else "not downloaded (${sizeOf(name)})")
            }
        }
    }

    private fun sizeOf(name: String) = if (name.startsWith("small")) "about 640 MB download" else "about 210 MB download"

    private fun chooseModel(name: String) {
        if (downloading || name == chosenModel) return
        if (SpeechModel.named(this, name).isDownloaded()) {
            chosenModel = name; refreshModelButtons(); return
        }
        val size = sizeOf(name)
        AlertDialog.Builder(this)
            .setTitle("Download the $name model?")
            .setMessage("It's $size. Use Wi-Fi if you can, and keep this screen open until it finishes.")
            .setPositiveButton("Download") { _, _ -> download(name) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun download(name: String) {
        downloading = true
        modelButtons.values.forEach { it.isEnabled = false }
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
                runOnUiThread { modelButtons.values.forEach { it.isEnabled = true }; refreshModelButtons() }
            }
        }
    }

    private fun save() {
        if (downloading) { Toast.makeText(this, "Wait for the download to finish.", Toast.LENGTH_SHORT).show(); return }
        Settings.setModel(this, chosenModel)
        Settings.setMicSource(this, chosenMic)
        Settings.setEmailMode(this, emailBox.isChecked)
        Settings.setLogOn(this, logBox.isChecked)
        Settings.setLanguage(this, Settings.LANGUAGES[languageSpinner.selectedItemPosition].second)
        Settings.setWordsText(this, wordsField.text.toString())
        Settings.setCorrectionsText(this, correctionsField.text.toString())
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        finish()
    }
}
